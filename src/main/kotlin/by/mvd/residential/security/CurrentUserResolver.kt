package by.mvd.residential.security

import by.mvd.residential.model.entity.ApiSession
import by.mvd.residential.model.entity.User
import by.mvd.residential.model.entity.validAccess
import by.mvd.residential.repository.ApiSessionRepository
import by.mvd.residential.repository.UserRepository
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant
import java.util.Base64
import java.util.HexFormat

@Component
class CurrentUserResolver(
    private val users: UserRepository,
    private val sessions: ApiSessionRepository,
    @Value("\${app.session.ttl:PT8H}") private val ttl: Duration
) {
    init {
        require(!ttl.isNegative && !ttl.isZero) { "app.session.ttl must be positive" }
    }

    private val random = SecureRandom()
    private val bearer = Regex("Bearer ([A-Za-z0-9_-]{43})", RegexOption.IGNORE_CASE)

    @Transactional
    fun issue(user: User, device: String? = null): String {
        val bytes = ByteArray(32).also(random::nextBytes)
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        val now = Instant.now()
        sessions.deleteExpired(now)
        val label = device?.take(64)?.filter { it.isLetterOrDigit() || it in " .-_" }?.trim()
        sessions.save(ApiSession(hash(token), user.id, now.plus(ttl), user.accessVersion,
            java.util.UUID.randomUUID().toString(), label, now))
        return token
    }

    fun resolve(authorizationHeader: String?): User? {
        val key = sessionKey(authorizationHeader) ?: return null
        val session = sessions.findById(key).orElse(null) ?: return null
        if (!session.expiresAt.isAfter(Instant.now())) return null
        return users.findById(session.userId).orElse(null)?.takeIf {
            it.validAccess() && it.accessVersion == session.accessVersion
        }
    }

    private fun hash(token: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.US_ASCII))
        return HexFormat.of().formatHex(digest)
    }

    @Transactional
    fun revoke(authorizationHeader: String?) {
        val key = sessionKey(authorizationHeader) ?: return
        sessions.deleteToken(key)
    }

    private fun sessionKey(header: String?): String? {
        val match = bearer.matchEntire(header ?: return null) ?: return null
        return hash(match.groupValues[1])
    }
}

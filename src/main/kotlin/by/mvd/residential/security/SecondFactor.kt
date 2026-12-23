package by.mvd.residential.security

import by.mvd.residential.model.entity.EmployeeFactor
import by.mvd.residential.model.entity.User
import by.mvd.residential.repository.FactorRepository
import by.mvd.residential.repository.UserRepository
import dev.samstevens.totp.code.DefaultCodeGenerator
import dev.samstevens.totp.secret.DefaultSecretGenerator
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

internal class PendingFactor(val owner: Long, val version: Long, val secret: String, val sealed: String) {
    val until: Instant = Instant.now().plusSeconds(300)
    var checks = 0
}

@Service
class SecondFactor(private val factors: FactorRepository, private val users: UserRepository,
                   private val notices: Notices) {
    private val random = SecureRandom()
    private val codes = DefaultCodeGenerator()
    private fun bytes(size: Int) = ByteArray(size).also(random::nextBytes)
    private fun encode(data: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(data)
    private fun digest(value: String) = encode(MessageDigest.getInstance("SHA-256").digest(value.toByteArray()))

    // Ключ расшифрования выводится заново при проверке пароля. Соль независима от хеша входа.
    private fun cipher(mode: Int, id: Long, password: String, salt: ByteArray, iv: ByteArray): Cipher {
        val spec = PBEKeySpec(password.toCharArray(), salt, 600_000, 256)
        val key = try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
                  finally { spec.clearPassword() }
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
                updateAAD("journal-totp-v1:$id".toByteArray())
            }
        } finally { key.fill(0) }
    }

    internal fun prepare(user: User, password: String): PendingFactor {
        val secret = DefaultSecretGenerator().generate()
        val salt = bytes(16)
        val iv = bytes(12)
        val encrypted = cipher(Cipher.ENCRYPT_MODE, user.id, password, salt, iv).doFinal(secret.toByteArray())
        return PendingFactor(user.id, user.accessVersion, secret, encode(salt + iv + encrypted))
    }

    private fun match(secret: String, code: String, after: Long): Long? {
        if (!code.matches(Regex("[0-9]{6}"))) return null
        val now = Instant.now().epochSecond / 30
        return listOf(now, now - 1, now + 1).firstOrNull {
            it > after && MessageDigest.isEqual(codes.generate(secret, it).toByteArray(), code.toByteArray())
        }
    }

    @Transactional
    internal fun enable(user: User, pending: PendingFactor, code: String): List<String> {
        if (pending.owner != user.id || pending.version != user.accessVersion || !Instant.now().isBefore(pending.until))
            throw ResponseStatusException(HttpStatus.GONE)
        val step = match(pending.secret, code, -1) ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST)
        if (users.renewSessions(user.id, user.accessVersion) != 1) throw ResponseStatusException(HttpStatus.CONFLICT)
        val recovery = List(8) { encode(bytes(16)) }
        factors.save(EmployeeFactor(user.id, pending.sealed, recovery.joinToString(",") { digest(it) }, step))
        notices.add(user.login, "Подключён или заменён второй фактор. Предыдущие сеансы отозваны.")
        return recovery
    }

    @Transactional
    fun verify(user: User, password: String, input: String?): Boolean {
        val factor = factors.forUpdate(user.id) ?: return true
        val code = input?.trim().orEmpty()
        if (code.isEmpty()) throw ResponseStatusException(HttpStatus.PRECONDITION_REQUIRED)
        if (code.length == 22) {
            val hashes = factor.recoveryHashes.split(",")
            val hash = digest(code)
            if (hash !in hashes) return false
            factor.recoveryHashes = hashes.filterNot { it == hash }.joinToString(",")
            notices.add(user.login, "Использован одноразовый резервный код входа.")
            return true
        }
        if (code.length != 6) return false
        val data = Base64.getUrlDecoder().decode(factor.sealedKey)
        val key = cipher(Cipher.DECRYPT_MODE, user.id, password, data.copyOfRange(0,16), data.copyOfRange(16,28))
        val secret = key.doFinal(data, 28, data.size - 28)
        val step = try { match(String(secret, Charsets.US_ASCII), code, factor.lastStep) }
                   finally { secret.fill(0) }
        if (step == null) return false
        factor.lastStep = step
        return true
    }
}

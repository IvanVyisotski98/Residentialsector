package by.mvd.residential.security

import org.springframework.stereotype.Component
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.HexFormat
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

@Component
class PasswordHasher {
    private val random = SecureRandom()
    private val hex = HexFormat.of()

    // v1: 16-byte salt, PBKDF2-HMAC-SHA256, 600,000 iterations, 256-bit result.
    private val format = Regex("v1:([0-9a-f]{32}):([0-9a-f]{64})")

    fun encode(password: String): String {
        val salt = ByteArray(16).also(random::nextBytes)
        return "v1:${hex.formatHex(salt)}:${hex.formatHex(derive(password, salt))}"
    }

    fun matches(password: String, encoded: String?): Boolean {
        val parts = format.matchEntire(encoded ?: return false) ?: return false
        val actual = derive(password, hex.parseHex(parts.groupValues[1]))
        return MessageDigest.isEqual(actual, hex.parseHex(parts.groupValues[2]))
    }

    private fun derive(password: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, 600_000, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}

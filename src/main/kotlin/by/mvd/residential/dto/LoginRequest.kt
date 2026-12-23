package by.mvd.residential.dto

data class LoginRequest(
    val login: String,
    val password: String,
    val code: String? = null,
    val device: String? = null
) {
    override fun toString() = "LoginRequest([redacted])"
}

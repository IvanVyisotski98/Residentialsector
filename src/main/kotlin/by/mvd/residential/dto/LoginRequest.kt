package by.mvd.residential.dto

data class LoginRequest(
    val login: String,
    val password: String
) {
    override fun toString() = "LoginRequest([redacted])"
}

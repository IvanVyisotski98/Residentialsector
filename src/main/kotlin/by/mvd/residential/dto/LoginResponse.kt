package by.mvd.residential.dto

data class LoginResponse(
    val token: String,
    val fullName: String,
    val userId: Long,
    val role: String,
    val scope: String
) {
    override fun toString() = "LoginResponse([redacted])"
}

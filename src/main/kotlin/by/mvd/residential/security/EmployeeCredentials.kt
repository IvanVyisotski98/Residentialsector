package by.mvd.residential.security

import by.mvd.residential.dto.LoginRequest
import by.mvd.residential.model.entity.User
import by.mvd.residential.model.entity.validAccess
import by.mvd.residential.repository.UserRepository
import org.springframework.stereotype.Component

@Component
class EmployeeCredentials(
    private val users: UserRepository,
    private val passwords: PasswordHasher,
    private val throttle: LoginThrottle
) {
    fun authenticate(request: LoginRequest): User? {
        if (request.login.isBlank() || request.login.length > 255) return null
        return throttle.check(request.login) {
            users.findByLogin(request.login)?.takeIf {
                passwords.matches(request.password, it.passwordHash) && it.validAccess()
            }
        }
    }
}

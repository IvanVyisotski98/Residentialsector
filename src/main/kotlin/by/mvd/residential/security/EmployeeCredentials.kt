package by.mvd.residential.security

import by.mvd.residential.dto.LoginRequest
import by.mvd.residential.model.entity.User
import by.mvd.residential.model.entity.validAccess
import by.mvd.residential.repository.UserRepository
import org.springframework.stereotype.Component

@Component
class EmployeeCredentials(private val users: UserRepository, private val passwords: PasswordHasher) {
    fun authenticate(request: LoginRequest): User? =
        users.findByLogin(request.login)?.takeIf { passwords.matches(request.password, it.passwordHash) && it.validAccess() }
}

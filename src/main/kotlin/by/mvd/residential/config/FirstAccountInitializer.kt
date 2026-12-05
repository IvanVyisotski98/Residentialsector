package by.mvd.residential.config

import by.mvd.residential.model.entity.User
import by.mvd.residential.repository.UserRepository
import by.mvd.residential.security.PasswordHasher
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.CommandLineRunner
import org.springframework.context.annotation.Profile
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Component

@Component
@Profile("!dev")
class FirstAccountInitializer(
    private val users: UserRepository,
    private val passwords: PasswordHasher,
    @Value("\${BOOTSTRAP_LOGIN:}") private val login: String,
    @Value("\${BOOTSTRAP_PASSWORD:}") private val password: String
) : CommandLineRunner {
    override fun run(vararg args: String) {
        if (login.isEmpty() && password.isEmpty()) return
        val name = login.trim()
        require(name.isNotEmpty() && password.isNotBlank()) {
            "Set both BOOTSTRAP_LOGIN and BOOTSTRAP_PASSWORD to create the first account"
        }
        if (users.count() != 0L) return
        try {
            users.saveAndFlush(User(login = name, passwordHash = passwords.encode(password), fullName = name))
        } catch (e: DataIntegrityViolationException) {
            // Another instance may have created the same account during startup.
            if (users.findByLogin(name) == null) throw e
        }
    }
}

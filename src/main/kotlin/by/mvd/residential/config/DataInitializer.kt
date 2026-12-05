package by.mvd.residential.config

import by.mvd.residential.model.entity.User
import by.mvd.residential.security.PasswordHasher
import by.mvd.residential.repository.UserRepository
import org.springframework.boot.CommandLineRunner
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile

/**
 * Тестовая учётная запись создаётся по запросу только для локальной разработки.
 */
@Configuration
@Profile("dev")
class DataInitializer {

    @Bean
    fun init(
        userRepository: UserRepository,
        passwords: PasswordHasher,
        @Value("\${app.dev.admin-password:}") password: String
    ): CommandLineRunner {
        return CommandLineRunner {
            if (password.isNotBlank() && userRepository.findByLogin("admin") == null) {
                val admin = User(
                    login = "admin",
                    passwordHash = passwords.encode(password),
                    fullName = "Иванов И.И.",
                    districtId = 1
                )
                userRepository.save(admin)
                println("✅ Тестовый пользователь 'admin' создан")
            }
        }
    }
}

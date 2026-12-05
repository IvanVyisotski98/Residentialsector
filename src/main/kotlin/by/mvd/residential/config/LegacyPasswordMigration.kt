package by.mvd.residential.config

import by.mvd.residential.repository.UserRepository
import by.mvd.residential.security.PasswordHasher
import org.springframework.boot.CommandLineRunner
import org.springframework.stereotype.Component

@Component
class LegacyPasswordMigration(
    private val users: UserRepository,
    private val passwords: PasswordHasher
) : CommandLineRunner {
    override fun run(vararg args: String) {
        while (true) {
            val batch = users.findFirst50ByPasswordHashIsNullOrderByIdAsc()
            if (batch.isEmpty()) return
            for (user in batch) {
                users.replaceLegacyPassword(user.id, user.legacyPassword, passwords.encode(user.legacyPassword))
            }
        }
    }
}

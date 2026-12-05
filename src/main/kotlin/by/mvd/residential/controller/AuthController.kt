package by.mvd.residential.controller

import by.mvd.residential.dto.LoginRequest
import by.mvd.residential.dto.LoginResponse
import by.mvd.residential.repository.UserRepository
import by.mvd.residential.security.CurrentUserResolver
import by.mvd.residential.security.PasswordHasher
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/api/auth")
@CrossOrigin(origins = ["*"])
class AuthController(
    private val userRepository: UserRepository,
    private val sessions: CurrentUserResolver,
    private val passwords: PasswordHasher
) {

    @PostMapping("/login")
    fun login(@RequestBody request: LoginRequest): ResponseEntity<Any> {
        val user = userRepository.findByLogin(request.login)

        return if (user != null && passwords.matches(request.password, user.passwordHash)) {
            ResponseEntity.ok(
                LoginResponse(
                    token = sessions.issue(user),
                    fullName = user.fullName,
                    userId = user.id
                )
            )
        } else {
            ResponseEntity.status(401).body(mapOf("error" to "Неверный логин или пароль"))
        }
    }

    @PostMapping("/logout")
    fun logout(@RequestHeader(HttpHeaders.AUTHORIZATION, required = false) authorization: String?): ResponseEntity<Void> {
        sessions.revoke(authorization)
        return ResponseEntity.noContent().build()
    }
}

package by.mvd.residential.controller

import by.mvd.residential.dto.LoginRequest
import by.mvd.residential.dto.LoginResponse
import by.mvd.residential.security.EmployeeCredentials
import by.mvd.residential.security.CurrentUserResolver
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/api/auth")
@CrossOrigin(origins = ["*"])
class AuthController(
    private val credentials: EmployeeCredentials,
    private val sessions: CurrentUserResolver
) {

    @PostMapping("/login")
    fun login(@RequestBody request: LoginRequest): ResponseEntity<Any> {
        val user = credentials.authenticate(request)

        return if (user != null) {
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

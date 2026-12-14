package by.mvd.residential.controller

import by.mvd.residential.dto.LoginRequest
import by.mvd.residential.model.entity.scopeLabel
import by.mvd.residential.model.entity.AccessRole
import by.mvd.residential.model.entity.Operation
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
    private val sessions: CurrentUserResolver,
    private val audit: ActivityLog
) {

    @PostMapping("/login")
    fun login(@RequestBody request: LoginRequest): ResponseEntity<Any> {
        val user = credentials.authenticate(request)

        if (user?.accessRole == AccessRole.ADMIN) {
            return ResponseEntity.status(403).body(mapOf("error" to "Управление сотрудниками доступно на сайте"))
        }
        return if (user != null) {
            val token = sessions.issue(user)
            audit.write(user, Operation.LOGIN, "Android")
            ResponseEntity.ok(
                LoginResponse(
                    token = token,
                    fullName = user.fullName,
                    userId = user.id,
                    role = user.accessRole.name,
                    scope = user.scopeLabel()
                )
            )
        } else {
            ResponseEntity.status(401).body(mapOf("error" to "Неверный логин или пароль"))
        }
    }

    @PostMapping("/logout")
    fun logout(@RequestHeader(HttpHeaders.AUTHORIZATION, required = false) authorization: String?): ResponseEntity<Void> {
        val user = sessions.resolve(authorization)
        sessions.revoke(authorization)
        if (user != null) audit.write(user, Operation.SESSION_END, "Android")
        return ResponseEntity.noContent().build()
    }
}

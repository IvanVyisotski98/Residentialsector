package by.mvd.residential.controller

import by.mvd.residential.security.LoginPaused
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice

@RestControllerAdvice(assignableTypes = [AuthController::class, WebJournalController::class,
    CitizenExportController::class, AccountSecurityController::class])
class LoginPauseHandler {
    @ExceptionHandler(LoginPaused::class)
    fun paused(pause: LoginPaused): ResponseEntity<Void> =
        ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
            .header(HttpHeaders.RETRY_AFTER, pause.retryAfterSeconds.toString())
            .build()
}

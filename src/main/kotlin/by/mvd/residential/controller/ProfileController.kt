package by.mvd.residential.controller

import by.mvd.residential.dto.ProfileDto
import by.mvd.residential.dto.toProfileDto
import by.mvd.residential.repository.UserRepository
import by.mvd.residential.config.CURRENT_USER
import by.mvd.residential.model.entity.User
import jakarta.validation.Valid
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*

/**
 * Профиль участкового, вошедшего в приложение.
 */
@RestController
@RequestMapping("/api/profile")
class ProfileController(
    private val userRepository: UserRepository
) {

    @GetMapping
    fun get(
        @RequestAttribute(CURRENT_USER) user: User
    ): ResponseEntity<ProfileDto> {
        return ResponseEntity.ok(user.toProfileDto())
    }

    @PutMapping
    fun update(
        @RequestAttribute(CURRENT_USER) user: User,
        @Valid @RequestBody profile: ProfileDto
    ): ResponseEntity<ProfileDto> {
        val saved = userRepository.save(
            user.copy(
                // Пустое ФИО не затирает имя, заданное при создании учётной записи.
                fullName = profile.fullName.trim().ifEmpty { user.fullName },
                rank = profile.rank.trim(),
                position = profile.position.trim(),
                department = profile.department.trim(),
                totalAssigned = profile.totalAssigned
            )
        )

        return ResponseEntity.ok(saved.toProfileDto())
    }
}

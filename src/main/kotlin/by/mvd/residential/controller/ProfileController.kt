package by.mvd.residential.controller

import by.mvd.residential.dto.ProfileDto
import by.mvd.residential.dto.toProfileDto
import by.mvd.residential.repository.UserRepository
import by.mvd.residential.config.CURRENT_USER
import by.mvd.residential.model.entity.User
import jakarta.validation.Valid
import org.springframework.http.ResponseEntity
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*

/**
 * Профиль участкового, вошедшего в приложение.
 */
@RestController
@RequestMapping("/api/profile")
class ProfileController(
    private val userRepository: UserRepository,
    private val audit: ActivityLog
) {

    @GetMapping
    fun get(
        @RequestAttribute(CURRENT_USER) user: User
    ): ResponseEntity<ProfileDto> {
        return ResponseEntity.ok(user.toProfileDto())
    }

    @Transactional
    @PutMapping
    fun update(
        @RequestAttribute(CURRENT_USER) user: User,
        @Valid @RequestBody profile: ProfileDto
    ): ResponseEntity<ProfileDto> {
        val current = checkNotNull(userRepository.lockById(user.id))
        // Старый офлайн-профиль не должен затереть новую численность, заданную руководителем.
        val total = if (profile.previousAssigned != null && profile.previousAssigned != (current.totalAssigned ?: 0))
            current.totalAssigned else profile.totalAssigned
        val saved = userRepository.save(
            current.copy(
                // Пустое ФИО не затирает имя, заданное при создании учётной записи.
                fullName = profile.fullName.trim().ifEmpty { current.fullName },
                rank = profile.rank.trim(),
                position = profile.position.trim(),
                department = profile.department.trim(),
                totalAssigned = total
            )
        )

        if (total != current.totalAssigned)
            audit.write(user, by.mvd.residential.model.entity.Operation.POPULATION, "Android", user, amount = total)
        return ResponseEntity.ok(saved.toProfileDto())
    }
}

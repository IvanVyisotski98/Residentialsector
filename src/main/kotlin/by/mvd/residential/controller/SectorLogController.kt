package by.mvd.residential.controller

import by.mvd.residential.model.entity.SectorLog
import by.mvd.residential.model.entity.User
import by.mvd.residential.config.CURRENT_USER
import by.mvd.residential.repository.SectorLogRepository
import by.mvd.residential.repository.UserRepository
import org.springframework.transaction.annotation.Transactional
import org.springframework.http.HttpStatus
import org.springframework.web.server.ResponseStatusException
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/api/sector-logs", "/api/me/sector-logs")
@CrossOrigin(origins = ["*"])
class SectorLogController(
    private val repository: SectorLogRepository,
    private val users: UserRepository
) {

    @GetMapping
    fun getAll(@RequestAttribute(CURRENT_USER) user: User): List<SectorLog> = repository.findByOwnerId(user.id)

    @PostMapping
    @Transactional
    fun create(@RequestAttribute(CURRENT_USER) user: User, @RequestBody log: SectorLog): SectorLog {
        val key = log.clientRequestId
        if (key != null) {
            // Параллельные повторы одного сотрудника должны увидеть первую вставку.
            users.lockById(user.id) ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED)
            repository.findByOwnerIdAndClientRequestId(user.id, key)?.let { return it }
        }
        return repository.save(log.copy(id = 0, userId = user.id, ownerId = user.id))
    }

    @DeleteMapping("/{id}")
    @Transactional
    fun delete(@RequestAttribute(CURRENT_USER) user: User, @PathVariable id: Long) {
        if (repository.deleteOwned(id, user.id) == 0) throw ResponseStatusException(HttpStatus.NOT_FOUND)
    }

    @GetMapping("/search")
    fun search(@RequestAttribute(CURRENT_USER) user: User, @RequestParam name: String): List<SectorLog> =
        repository.findByOwnerIdAndFullNameContainingIgnoreCase(user.id, name)
}

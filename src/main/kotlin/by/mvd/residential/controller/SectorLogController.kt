package by.mvd.residential.controller

import by.mvd.residential.model.entity.SectorLog
import by.mvd.residential.model.entity.User
import by.mvd.residential.model.entity.Operation
import by.mvd.residential.model.entity.AccessRole
import by.mvd.residential.config.CURRENT_USER
import by.mvd.residential.repository.SectorLogRepository
import by.mvd.residential.repository.UserRepository
import by.mvd.residential.repository.RemovalRepository
import org.springframework.transaction.annotation.Transactional
import org.springframework.http.HttpStatus
import org.springframework.web.server.ResponseStatusException
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/api/sector-logs", "/api/me/sector-logs")
@CrossOrigin(origins = ["*"])
class SectorLogController(
    private val repository: SectorLogRepository,
    private val removals: RemovalRepository,
    private val users: UserRepository,
    private val audit: ActivityLog
) {

    @GetMapping
    fun getAll(@RequestAttribute(CURRENT_USER) user: User): List<SectorLog> =
        repository.findByOwnerId(user.id).also { audit.write(user, Operation.SYNC, "Android", amount = it.size) }

    @PostMapping
    @Transactional(noRollbackFor = [ResponseStatusException::class])
    fun create(@RequestAttribute(CURRENT_USER) user: User, @RequestBody log: SectorLog): SectorLog {
        val current = users.lockById(user.id) ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED)
        if (current.blocked || current.accessRole != AccessRole.OFFICER || current.accessVersion != user.accessVersion)
            throw ResponseStatusException(HttpStatus.UNAUTHORIZED)
        val key = log.clientRequestId
        if (key != null) {
            // Параллельные повторы одного сотрудника должны увидеть первую вставку.
            repository.findByOwnerIdAndClientRequestId(user.id, key)?.let { return it }
            removals.findByOwnerIdAndRequestId(user.id, key)?.let {
                return SectorLog(id = it.recordId, clientRequestId = key)
            }
        }
        if (!current.entryEnabled) {
            audit.write(current, Operation.ENTRY_DENIED, "Android")
            throw ResponseStatusException(HttpStatus.FORBIDDEN)
        }
        val saved = repository.save(log.copy(id = 0, userId = user.id, ownerId = user.id))
        audit.write(current, Operation.ENTRY, "Android", recordId = saved.id)
        return saved
    }

    // Старые версии Android всё ещё могут присылать команды из очереди.
    @DeleteMapping("/{id}")
    fun delete(): Unit = throw ResponseStatusException(HttpStatus.FORBIDDEN)

    @GetMapping("/search")
    fun search(@RequestAttribute(CURRENT_USER) user: User, @RequestParam name: String): List<SectorLog> =
        repository.findByOwnerIdAndFullNameContainingIgnoreCase(user.id, name)
}

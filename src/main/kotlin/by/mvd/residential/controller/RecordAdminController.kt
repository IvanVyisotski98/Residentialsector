package by.mvd.residential.controller

import by.mvd.residential.model.entity.*
import by.mvd.residential.repository.*
import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.Valid
import org.springframework.data.domain.PageRequest
import org.springframework.http.HttpStatus
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException

@RestController
@RequestMapping("/web/accounts/{owner}/records")
class RecordAdminController(private val users: UserRepository, private val logs: SectorLogRepository,
                            private val removals: RemovalRepository, private val audit: ActivityLog) {

    private fun admin(request: HttpServletRequest): User {
        val viewer = users.webEmployee(request)
        if (viewer.accessRole != AccessRole.ADMIN) throw ResponseStatusException(HttpStatus.FORBIDDEN)
        return viewer
    }

    // Только список выбранного участкового, без телефонов, заметок и полных карточек.
    @PostMapping("/search", consumes = ["application/json"])
    fun list(request: HttpServletRequest, @PathVariable owner: Long,
             @Valid @RequestBody input: StaffSearch): JournalPage {
        admin(request)
        if (users.findById(owner).orElse(null)?.accessRole != AccessRole.OFFICER) missing()
        val filter = matchingEntries(input.query, null, null, null, VisitOrder.NEWEST)
            .and { root, _, cb -> cb.equal(root.get<Long>("ownerId"), owner) }
        val page = logs.findAll(filter, PageRequest.of(input.page, 20))
        return JournalPage(page.content.map { it.row() }, page.totalElements, page.totalPages)
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    fun remove(request: HttpServletRequest, @PathVariable owner: Long, @PathVariable id: Long) =
        remove(admin(request), owner, id, citizenOnly = false)

    @DeleteMapping("/{id}/citizen")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    fun clearCitizen(request: HttpServletRequest, @PathVariable owner: Long, @PathVariable id: Long) =
        remove(admin(request), owner, id, citizenOnly = true)

    private fun remove(admin: User, owner: Long, id: Long, citizenOnly: Boolean) {
        val officer = users.lockById(owner)?.takeIf { it.accessRole == AccessRole.OFFICER } ?: missing()
        val record = logs.findByIdAndOwnerId(id, owner) ?: missing()
        if (citizenOnly) {
            logs.save(record.copy(fullName = "", birthDate = "", phone = "", workPlace = "", sex = null,
                hasWeapon = false, residentsInfo = "", notes = ""))
        } else if (logs.deleteOwned(id, owner) != 1) missing()
        audit.write(admin, if (citizenOnly) Operation.CLEAR else Operation.REMOVE, target = officer, recordId = id)
        removals.save(RecordRemoval(recordId = id, ownerId = owner, adminId = admin.id,
            requestId = if (citizenOnly) null else record.clientRequestId, citizenOnly = citizenOnly))
    }

    private fun missing(): Nothing = throw ResponseStatusException(HttpStatus.NOT_FOUND)
}

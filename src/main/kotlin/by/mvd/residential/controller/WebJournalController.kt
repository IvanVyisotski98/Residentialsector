package by.mvd.residential.controller

import by.mvd.residential.dto.LoginRequest
import by.mvd.residential.model.entity.PremisesStatus
import by.mvd.residential.model.entity.SectorLog
import by.mvd.residential.model.entity.User
import by.mvd.residential.repository.SectorLogRepository
import by.mvd.residential.repository.VisitOrder
import by.mvd.residential.repository.journalEntries
import by.mvd.residential.repository.UserRepository
import by.mvd.residential.security.EmployeeCredentials
import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Size
import org.springframework.data.domain.PageRequest
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException
import java.time.LocalDate

private const val WEB_OWNER = "journal.owner"
data class JournalSearch(@field:Size(max = 160) val query: String = "", val status: PremisesStatus? = null,
                         val from: LocalDate? = null, val through: LocalDate? = null, val order: VisitOrder = VisitOrder.NEWEST,
                         @field:Min(0) @field:Max(80_000_000) val page: Int = 0)
data class JournalEmployee(val fullName: String, val department: String)
data class JournalRow(val id: String, val fullName: String, val address: String, val date: String, val status: PremisesStatus)
data class JournalPage(val records: List<JournalRow>, val total: Long, val pages: Int)

private fun User.employee() = JournalEmployee(fullName.ifBlank { login }, department.orEmpty())
private fun SectorLog.row() = JournalRow(id.toString(), fullName,
    listOf(region, city, street, house, apartment?.takeIf { it.isNotBlank() }?.let { "кв. $it" })
        .filterNotNull().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", "),
    date, premisesStatus ?: PremisesStatus.RESIDENTIAL)

@RestController
@RequestMapping("/web")
class WebJournalController(private val credentials: EmployeeCredentials, private val users: UserRepository,
                           private val logs: SectorLogRepository) {
    @PostMapping("/session", consumes = ["application/json"])
    fun login(@RequestBody input: LoginRequest, request: HttpServletRequest): JournalEmployee {
        val employee = credentials.authenticate(input) ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED)
        request.getSession(false)?.invalidate()
        request.getSession(true).setAttribute(WEB_OWNER, employee.id)
        return employee.employee()
    }

    @GetMapping("/session")
    fun session(request: HttpServletRequest) = employee(request).employee()

    @DeleteMapping("/session")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun logout(request: HttpServletRequest) {
        request.getSession(false)?.invalidate()
    }

    @PostMapping("/records/search", consumes = ["application/json"])
    fun search(@Valid @RequestBody input: JournalSearch, request: HttpServletRequest): JournalPage {
        val owner = employee(request).id
        if (input.from != null && input.through != null && input.from > input.through) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Дата начала позже даты окончания")
        }
        val filter = journalEntries(owner, input.query, input.status, input.from, input.through, input.order)
        val result = logs.findAll(filter, PageRequest.of(input.page, 25))
        return JournalPage(result.content.map { it.row() }, result.totalElements, result.totalPages)
    }

    @GetMapping("/records/{id}")
    fun detail(@PathVariable id: Long, request: HttpServletRequest): Map<String, Any?> {
        val record = logs.findByIdAndOwnerId(id, employee(request).id) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)
        return mapOf("record" to record.row(), "birthDate" to record.birthDate, "sex" to record.sex,
            "phone" to record.phone, "workPlace" to record.workPlace, "residentsInfo" to record.residentsInfo,
            "notes" to record.notes, "hasWeapon" to record.hasWeapon, "isWatchListed" to record.isWatchListed)
    }

    private fun employee(request: HttpServletRequest): User {
        val id = request.getSession(false)?.getAttribute(WEB_OWNER) as? Long
            ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED)
        return users.findById(id).orElseThrow { ResponseStatusException(HttpStatus.UNAUTHORIZED) }
    }
}

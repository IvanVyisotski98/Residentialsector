package by.mvd.residential.controller

import by.mvd.residential.dto.LoginRequest
import by.mvd.residential.model.entity.PremisesStatus
import by.mvd.residential.model.entity.SectorLog
import by.mvd.residential.model.entity.User
import by.mvd.residential.model.entity.AccessRole
import by.mvd.residential.model.entity.Operation
import by.mvd.residential.model.entity.validAccess
import by.mvd.residential.model.entity.scopeLabel
import by.mvd.residential.config.CURRENT_USER
import by.mvd.residential.repository.visibleTo
import org.springframework.stereotype.Service
import by.mvd.residential.repository.SectorLogRepository
import by.mvd.residential.repository.VisitOrder
import by.mvd.residential.repository.JournalCategory
import by.mvd.residential.repository.inCategory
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

internal const val WEB_OWNER = "journal.owner"
internal const val WEB_VERSION = "journal.version"
data class JournalSearch(@field:Size(max = 160) val query: String = "", val status: PremisesStatus? = null,
                         val from: LocalDate? = null, val through: LocalDate? = null, val order: VisitOrder = VisitOrder.NEWEST,
                         @field:Min(0) @field:Max(80_000_000) val page: Int = 0,
                         val category: JournalCategory = JournalCategory.ALL)
data class JournalEmployee(val fullName: String, val department: String, val role: String, val roleLabel: String, val scope: String, val position: String, val canExport: Boolean)
data class JournalRow(val id: String, val fullName: String, val address: String, val date: String, val status: PremisesStatus)
data class JournalPage(val records: List<JournalRow>, val total: Long, val pages: Int)

data class MobileOverview(val employee: JournalEmployee, val overview: Overview)

private fun User.employee() = JournalEmployee(fullName.ifBlank { login }, accessUnit ?: department.orEmpty(), accessRole.name, accessRole.label, scopeLabel(),
    position?.trim()?.takeIf { it.isNotBlank() } ?: accessRole.label, accessRole.supervisor && exportEnabled)
internal fun SectorLog.row() = JournalRow(id.toString(), fullName,
    listOf(region, city, street, house, apartment?.takeIf { it.isNotBlank() }?.let { "кв. $it" })
        .filterNotNull().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", "),
    date, premisesStatus ?: PremisesStatus.RESIDENTIAL)

@RestController
@RequestMapping("/web")
class WebJournalController(private val credentials: EmployeeCredentials, private val users: UserRepository,
                           private val journal: JournalReader, private val audit: ActivityLog,
                           private val devices: DeviceRegistry) {
    @PostMapping("/session", consumes = ["application/json"])
    fun login(@RequestBody input: LoginRequest, request: HttpServletRequest): JournalEmployee {
        val employee = credentials.authenticate(input) ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED)
        request.getSession(false)?.invalidate()
        request.getSession(true).apply {
            setAttribute(WEB_OWNER, employee.id)
            setAttribute(WEB_VERSION, employee.accessVersion)
            devices.register(this, employee.id, request.getHeader("User-Agent").orEmpty())
        }
        audit.write(employee, Operation.LOGIN)
        return employee.employee()
    }

    @GetMapping("/session")
    fun session(request: HttpServletRequest) = users.webEmployee(request).employee()

    @DeleteMapping("/session")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun logout(request: HttpServletRequest) {
        val session = request.getSession(false) ?: return
        val id = session.getAttribute(WEB_OWNER) as? Long
        session.invalidate()
        if (id != null) users.findById(id).ifPresent { audit.write(it, Operation.SESSION_END) }
    }

    @PostMapping("/records/search", consumes = ["application/json"])
    fun search(@Valid @RequestBody input: JournalSearch, request: HttpServletRequest): JournalPage {
        return journal.search(users.webEmployee(request), input)
    }

    @GetMapping("/records/{id}")
    fun detail(@PathVariable id: Long, request: HttpServletRequest) = journal.detail(users.webEmployee(request), id)
}

internal fun UserRepository.webEmployee(request: HttpServletRequest): User {
    val session = request.getSession(false)
    val id = session?.getAttribute(WEB_OWNER) as? Long ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED)
    val employee = findById(id).orElse(null)
    if (employee == null || !employee.validAccess() || session.getAttribute(WEB_VERSION) != employee.accessVersion) {
        session.invalidate()
        throw ResponseStatusException(HttpStatus.UNAUTHORIZED)
    }
    return employee
}

// Руководителям доступен только постраничный просмотр. Синхронизация Android остаётся личной.
@RestController
@RequestMapping("/api/me/review")
class ReviewController(private val journal: JournalReader, private val coverage: CoverageService,
                       private val population: PopulationService) {
    @PostMapping("/population/search", consumes = ["application/json"])
    fun population(@RequestAttribute(CURRENT_USER) user: User, @Valid @RequestBody input: StaffSearch) =
        population.list(user, input)

    @PutMapping("/population/{id}", consumes = ["application/json"])
    fun adjust(@RequestAttribute(CURRENT_USER) user: User, @PathVariable id: Long,
               @Valid @RequestBody input: PopulationChange) = population.update(user, id, input, "Android")

    @GetMapping("/overview")
    fun overview(@RequestAttribute(CURRENT_USER) user: User) =
        MobileOverview(user.employee(), coverage.forViewer(user))


    @PostMapping("/search")
    fun search(@RequestAttribute(CURRENT_USER) user: User, @Valid @RequestBody input: JournalSearch) =
        journal.search(user, input)

    @GetMapping("/{id}")
    fun detail(@RequestAttribute(CURRENT_USER) user: User, @PathVariable id: Long) = journal.detail(user, id)
}

@Service
class JournalReader(private val logs: SectorLogRepository) {
    private fun requireJournal(viewer: User) {
        if (!viewer.validAccess() || viewer.accessRole == AccessRole.ADMIN)
            throw ResponseStatusException(HttpStatus.FORBIDDEN)
    }

    fun search(viewer: User, input: JournalSearch): JournalPage {
        requireJournal(viewer)
        if (input.from != null && input.through != null && input.from > input.through) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Дата начала позже даты окончания")
        }
        val filter = journalEntries(viewer, input.query, input.status, input.from, input.through, input.order)
            .and(inCategory(viewer, input.category))
        val result = logs.findAll(filter, PageRequest.of(input.page, 25))
        return JournalPage(result.content.map { it.row() }, result.totalElements, result.totalPages)
    }

    fun detail(viewer: User, id: Long): Map<String, Any?> {
        requireJournal(viewer)
        val filter = visibleTo(viewer).and { root, _, cb -> cb.equal(root.get<Long>("id"), id) }
        val record = logs.findOne(filter).orElseThrow { ResponseStatusException(HttpStatus.NOT_FOUND) }
        return mapOf("record" to record.row(), "birthDate" to record.birthDate, "sex" to record.sex,
            "phone" to record.phone, "workPlace" to record.workPlace, "residentsInfo" to record.residentsInfo,
            "notes" to record.notes, "hasWeapon" to record.hasWeapon, "isWatchListed" to record.isWatchListed)
    }
}

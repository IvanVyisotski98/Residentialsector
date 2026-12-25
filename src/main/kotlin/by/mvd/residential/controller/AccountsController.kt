package by.mvd.residential.controller

import by.mvd.residential.model.Territories
import by.mvd.residential.model.entity.Operation
import by.mvd.residential.repository.SectorLogRepository
import org.springframework.data.jpa.domain.Specification
import by.mvd.residential.model.entity.AccessRole
import by.mvd.residential.model.entity.User
import by.mvd.residential.repository.UserRepository
import by.mvd.residential.security.PasswordHasher
import jakarta.servlet.http.HttpServletRequest
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Sort
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException

private fun checkedCouncil(role: AccessRole, region: String?, district: String?, name: String?): String? {
    if (role != AccessRole.OFFICER || (name != null && name !in Territories.councils(region, district))) {
        throw ResponseStatusException(HttpStatus.BAD_REQUEST)
    }
    return name
}

data class Assignment(
    val login: String, val fullName: String, val role: AccessRole, val unit: String,
    val region: String? = null, val district: String? = null, val council: String? = null
) {
    fun account(hash: String): User {
        val area = region?.trim()?.takeIf(String::isNotEmpty)
        val districtName = district?.trim()?.takeIf(String::isNotEmpty)
        val local = role == AccessRole.DISTRICT_HEAD || role == AccessRole.OFFICER
        val regional = local || role == AccessRole.REGION
        if (!login.matches(Regex("[a-zA-Z0-9._-]{3,64}")) || fullName.isBlank() || fullName.length > 255 ||
            unit.isBlank() || unit.length > 160 || (area?.length ?: 0) > 120 || (districtName?.length ?: 0) > 120 ||
            regional != (area != null) || local != (districtName != null)) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST)
        }
        return User(login = login, fullName = fullName.trim(), passwordHash = hash, department = unit.trim(),
            accessUnit = unit.trim(), accessRole = role, accessRegion = area, accessDistrict = districtName,
            accessCouncil = council?.let { checkedCouncil(role, area, districtName, it) })
    }
}

class AccountRequest(val assignment: Assignment, val password: String,
                     val entryEnabled: Boolean = true, val exportEnabled: Boolean = false)
data class AccessChange(val assignment: Assignment, val version: Long, val entryEnabled: Boolean, val exportEnabled: Boolean)
data class AccountSearch(val query: String = "", val role: AccessRole? = null, val page: Int = 0, val blocked: Boolean? = null,
                         val mobile: MobileStatus? = null)
data class CouncilRequest(val council: String)
data class BlockRequest(val blocked: Boolean)
data class AccountInfo(val id: String, val login: String, val fullName: String, val role: String,
                       val roleLabel: String, val unit: String, val region: String?, val district: String?, val blocked: Boolean,
                       val council: String?, val entryEnabled: Boolean, val exportEnabled: Boolean, val version: Long,
                       val mobile: MobileInventory? = null)
data class AccountPage(val accounts: List<AccountInfo>, val pages: Int, val total: Long, val mobile: MobileSummary)
private fun User.info(mobile: MobileInventory? = null) = AccountInfo(id.toString(), login, fullName, accessRole.name, accessRole.label,
    accessUnit.orEmpty(), accessRegion, accessDistrict, blocked, accessCouncil, accessRole == AccessRole.OFFICER && entryEnabled,
    accessRole.supervisor && exportEnabled, accessVersion, mobile)

@RestController
@RequestMapping("/web/accounts")
class AccountsController(private val users: UserRepository, private val service: AccountService, private val inventory: AndroidInventory) {
    @GetMapping("/territories")
    fun territories(request: HttpServletRequest): Map<String, Map<String, List<String>>> {
        users.administrator(request)
        return mapOf("regions" to Territories.regions, "councils" to Territories.councilsByDistrict)
    }

    @GetMapping
    fun list(@RequestParam(defaultValue = "0") page: Int, request: HttpServletRequest): AccountPage {
        return search(AccountSearch(page = page), request)
    }

    @PostMapping("/search", consumes = ["application/json"])
    fun search(@RequestBody input: AccountSearch, request: HttpServletRequest): AccountPage {
        users.administrator(request)
        if (input.page !in 0..80_000_000 || input.query.length > 255) throw ResponseStatusException(HttpStatus.BAD_REQUEST)
        val term = input.query.trim().lowercase()
        val spec = Specification<User> { row, _, cb ->
            val tests = mutableListOf<jakarta.persistence.criteria.Predicate>()
            input.role?.let { tests += cb.equal(row.get<AccessRole>("accessRole"), it) }
            input.blocked?.let { tests += cb.equal(row.get<Boolean>("blocked"), it) }
            if (term.isNotEmpty()) tests += cb.or(*listOf("login", "fullName", "accessUnit", "accessRegion", "accessDistrict")
                .map { cb.gt(cb.locate(cb.lower(row.get<String>(it)), term), 0) }.toTypedArray())
            cb.and(*tests.toTypedArray())
        }
        val snapshot = inventory.snapshot()
        val filtered = input.mobile?.let { spec.and(snapshot.matching(it)) } ?: spec
        val result = users.findAll(filtered, PageRequest.of(input.page, 25, Sort.by("login")))
        val phones = inventory.phones(result.content.map { it.id })
        val rows = result.content.map {
            it.info(if (it.accessRole == AccessRole.ADMIN) null else snapshot.forUser(phones[it.id].orEmpty()))
        }
        return AccountPage(rows, result.totalPages, result.totalElements, inventory.summary(snapshot))
    }

    @PostMapping(consumes = ["application/json"])
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@RequestBody input: AccountRequest, request: HttpServletRequest): AccountInfo {
        val admin = users.administrator(request)
        if (input.assignment.role == AccessRole.ADMIN) throw ResponseStatusException(HttpStatus.FORBIDDEN)
        if (input.password.length !in 16..128 || input.password.isBlank()) throw ResponseStatusException(HttpStatus.BAD_REQUEST)
        return try {
            service.create(admin, input).info()
        } catch (_: DataIntegrityViolationException) {
            throw ResponseStatusException(HttpStatus.CONFLICT)
        }
    }

    @PutMapping("/{id}/access", consumes = ["application/json"])
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun access(@PathVariable id: Long, @RequestBody input: AccessChange, request: HttpServletRequest) {
        service.update(users.administrator(request), id, input)
    }

    @PutMapping("/{id}/council", consumes = ["application/json"])
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun council(@PathVariable id: Long, @RequestBody input: CouncilRequest, request: HttpServletRequest) {
        service.setCouncil(users.administrator(request), id, input.council.ifEmpty { null })
    }

    @PutMapping("/{id}/block", consumes = ["application/json"])
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun block(@PathVariable id: Long, @RequestBody input: BlockRequest, request: HttpServletRequest) {
        service.setBlocked(users.administrator(request), id, input.blocked)
    }
}

@Service
class AccountService(private val users: UserRepository, private val passwords: PasswordHasher,
                     private val logs: SectorLogRepository, private val audit: ActivityLog) {
    private fun rights(role: AccessRole, entry: Boolean, export: Boolean): String =
        listOfNotNull(role.label, if (role == AccessRole.OFFICER) if (entry) "Ввод разрешён" else "Ввод запрещён" else null,
            if (role.supervisor) if (export) "Excel разрешён" else "Excel запрещён" else null).joinToString(" · ")

    @Transactional
    fun create(admin: User, input: AccountRequest): User {
        val role = input.assignment.role
        if (role == AccessRole.ADMIN || (input.exportEnabled && !role.supervisor))
            throw ResponseStatusException(HttpStatus.FORBIDDEN)
        if (users.findByLogin(input.assignment.login) != null) throw ResponseStatusException(HttpStatus.CONFLICT)
        val created = users.saveAndFlush(input.assignment.account(passwords.encode(input.password)).copy(
            entryEnabled = role == AccessRole.OFFICER && input.entryEnabled, exportEnabled = input.exportEnabled))
        audit.write(admin, Operation.CREATED, target = created, description = rights(role, created.entryEnabled, created.exportEnabled))
        return created
    }

    @Transactional
    fun update(admin: User, id: Long, input: AccessChange) {
        val old = users.lockById(id) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)
        val role = input.assignment.role
        if (old.accessRole == AccessRole.ADMIN || role == AccessRole.ADMIN ||
            (input.exportEnabled && !role.supervisor)) throw ResponseStatusException(HttpStatus.FORBIDDEN)
        if (old.login != input.assignment.login || old.accessVersion != input.version)
            throw ResponseStatusException(HttpStatus.CONFLICT)
        // Менять должность автора с записями можно только после решения о передаче его журнала.
        if (role != AccessRole.OFFICER && old.accessRole == AccessRole.OFFICER && logs.existsByOwnerId(id))
            throw ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY)
        val next = input.assignment.copy(fullName = old.fullName.ifBlank { old.login }).account("")
        val entry = role == AccessRole.OFFICER && input.entryEnabled
        users.changeAccess(id, role, next.accessRegion, next.accessDistrict, next.accessUnit!!,
            next.accessCouncil, entry, input.exportEnabled)
        audit.write(admin, Operation.ACCESS, target = old,
            description = old.accessRole.label + " → " + rights(role, entry, input.exportEnabled))
    }

    @Transactional
    fun setCouncil(admin: User, id: Long, name: String?) {
        val target = users.lockById(id) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)
        val council = checkedCouncil(target.accessRole, target.accessRegion, target.accessDistrict, name)
        if (target.accessCouncil != council) {
            users.changeCouncil(id, council)
            audit.write(admin, Operation.COUNCIL, target = target)
        }
    }

    @Transactional
    fun setBlocked(admin: User, id: Long, blocked: Boolean) {
        val target = users.lockById(id) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)
        if (target.accessRole == AccessRole.ADMIN) throw ResponseStatusException(HttpStatus.FORBIDDEN)
        if (target.blocked != blocked) {
            users.changeBlocked(id, blocked)
            audit.write(admin, if (blocked) Operation.BLOCK else Operation.UNBLOCK, target = target)
        }
    }
}

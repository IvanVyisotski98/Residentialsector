package by.mvd.residential.controller

import by.mvd.residential.model.Territories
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

class AccountRequest(val assignment: Assignment, val password: String)
data class CouncilRequest(val council: String)
data class BlockRequest(val blocked: Boolean)
data class AccountInfo(val id: String, val login: String, val fullName: String, val role: String,
                       val roleLabel: String, val unit: String, val region: String?, val district: String?, val blocked: Boolean,
                       val council: String?)
data class AccountPage(val accounts: List<AccountInfo>, val pages: Int, val total: Long)
private fun User.info() = AccountInfo(id.toString(), login, fullName, accessRole.name, accessRole.label,
    accessUnit.orEmpty(), accessRegion, accessDistrict, blocked, accessCouncil)

@RestController
@RequestMapping("/web/accounts")
class AccountsController(private val users: UserRepository, private val service: AccountService) {
    private fun admin(request: HttpServletRequest): User {
        val user = users.webEmployee(request)
        if (user.accessRole != AccessRole.ADMIN) throw ResponseStatusException(HttpStatus.FORBIDDEN)
        return user
    }

    @GetMapping("/territories")
    fun territories(request: HttpServletRequest): Map<String, Map<String, List<String>>> {
        admin(request)
        return mapOf("regions" to Territories.regions, "councils" to Territories.councilsByDistrict)
    }

    @GetMapping
    fun list(@RequestParam(defaultValue = "0") page: Int, request: HttpServletRequest): AccountPage {
        admin(request)
        if (page !in 0..80_000_000) throw ResponseStatusException(HttpStatus.BAD_REQUEST)
        val result = users.findAll(PageRequest.of(page, 25, Sort.by("login")))
        return AccountPage(result.content.map { it.info() }, result.totalPages, result.totalElements)
    }

    @PostMapping(consumes = ["application/json"])
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@RequestBody input: AccountRequest, request: HttpServletRequest): AccountInfo {
        admin(request)
        if (input.assignment.role == AccessRole.ADMIN) throw ResponseStatusException(HttpStatus.FORBIDDEN)
        if (input.password.length !in 16..128 || input.password.isBlank()) throw ResponseStatusException(HttpStatus.BAD_REQUEST)
        return try {
            service.create(input).info()
        } catch (_: DataIntegrityViolationException) {
            throw ResponseStatusException(HttpStatus.CONFLICT)
        }
    }

    @PutMapping("/{id}/council", consumes = ["application/json"])
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun council(@PathVariable id: Long, @RequestBody input: CouncilRequest, request: HttpServletRequest) {
        admin(request)
        service.setCouncil(id, input.council.ifEmpty { null })
    }

    @PutMapping("/{id}/block", consumes = ["application/json"])
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun block(@PathVariable id: Long, @RequestBody input: BlockRequest, request: HttpServletRequest) {
        admin(request)
        service.setBlocked(id, input.blocked)
    }
}

@Service
class AccountService(private val users: UserRepository, private val passwords: PasswordHasher) {
    @Transactional
    fun create(input: AccountRequest): User {
        if (users.findByLogin(input.assignment.login) != null) throw ResponseStatusException(HttpStatus.CONFLICT)
        return users.saveAndFlush(input.assignment.account(passwords.encode(input.password)))
    }

    @Transactional
    fun setCouncil(id: Long, name: String?) {
        val target = users.lockById(id) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)
        val council = checkedCouncil(target.accessRole, target.accessRegion, target.accessDistrict, name)
        if (target.accessCouncil != council) users.changeCouncil(id, council)
    }

    @Transactional
    fun setBlocked(id: Long, blocked: Boolean) {
        val target = users.lockById(id) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)
        if (target.accessRole == AccessRole.ADMIN) throw ResponseStatusException(HttpStatus.FORBIDDEN)
        if (target.blocked != blocked) users.changeBlocked(id, blocked)
    }
}

package by.mvd.residential.controller

import by.mvd.residential.model.entity.*
import by.mvd.residential.repository.UserRepository
import by.mvd.residential.repository.assignedOfficers
import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.Valid
import jakarta.validation.constraints.*
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Sort
import org.springframework.data.jpa.domain.Specification
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException

data class StaffSearch(@field:Size(max = 160) val query: String = "",
                       @field:Min(0) @field:Max(80_000_000) val page: Int = 0)
data class PopulationChange(
    @field:NotNull @field:Min(0) @field:Max(1_000_000) val total: Int?,
    @field:NotNull @field:Min(0) @field:Max(1_000_000) val expected: Int?
)
data class SectionPlan(val id: String, val name: String, val area: String, val total: Int)
data class PlanPage(val sections: List<SectionPlan>, val pages: Int, val total: Long)

private fun User.plan() = SectionPlan(id.toString(), fullName.ifBlank { login },
    listOfNotNull(accessRegion, accessDistrict, accessCouncil, accessUnit).distinct().joinToString(" · "),
    totalAssigned ?: 0)

@Service
class PopulationService(private val users: UserRepository, private val audit: ActivityLog) {
    private fun scope(viewer: User): Specification<User> {
        if (!viewer.validAccess() || viewer.accessRole == AccessRole.ADMIN)
            throw ResponseStatusException(HttpStatus.FORBIDDEN)
        return Specification { root, _, cb -> assignedOfficers(viewer, root, cb) }
    }

    @Transactional(readOnly = true)
    fun list(viewer: User, input: StaffSearch): PlanPage {
        val term = input.query.trim().lowercase()
        val filter = scope(viewer).and { root, _, cb ->
            if (term.isEmpty()) cb.conjunction()
            else cb.or(*listOf("fullName","accessUnit","accessRegion","accessDistrict","accessCouncil")
                .map { cb.gt(cb.locate(cb.lower(root.get<String>(it)), term), 0) }.toTypedArray())
        }
        val page = users.findAll(filter, PageRequest.of(input.page, 20, Sort.by("fullName","id")))
        return PlanPage(page.content.map { it.plan() }, page.totalPages, page.totalElements)
    }

    @Transactional
    fun update(viewer: User, id: Long, input: PopulationChange, channel: String = "Сайт"): SectionPlan {
        val filter = scope(viewer).and { root, _, cb -> cb.equal(root.get<Long>("id"), id) }
        if (!users.exists(filter)) throw ResponseStatusException(HttpStatus.NOT_FOUND)
        val target = users.lockById(id) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)
        val value = input.total ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST)
        if ((target.totalAssigned ?: 0) != input.expected) throw ResponseStatusException(HttpStatus.CONFLICT)
        users.changePopulation(target.id, value)
        audit.write(viewer, by.mvd.residential.model.entity.Operation.POPULATION, channel, target, amount = value)
        return target.plan().copy(total = value)
    }
}

@RestController
@RequestMapping("/web/population")
class PopulationController(private val users: UserRepository, private val service: PopulationService) {
    @PostMapping("/search", consumes = ["application/json"])
    fun list(request: HttpServletRequest, @Valid @RequestBody input: StaffSearch) =
        service.list(users.webEmployee(request), input)

    @PutMapping("/{id}", consumes = ["application/json"])
    fun update(request: HttpServletRequest, @PathVariable id: Long, @Valid @RequestBody input: PopulationChange) =
        service.update(users.webEmployee(request), id, input)
}

package by.mvd.residential.controller

import by.mvd.residential.model.entity.*
import by.mvd.residential.repository.UserRepository
import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.Valid
import jakarta.validation.constraints.*
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Sort
import org.springframework.data.jpa.domain.Specification
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.JpaSpecificationExecutor
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException
import java.time.*

interface ActivityRepository : JpaRepository<Activity, Long>, JpaSpecificationExecutor<Activity> {
    fun countByOperationAndOccurredAtGreaterThanEqual(operation: Operation, start: Instant): Long
}

@Service
class ActivityLog(private val events: ActivityRepository) {
    fun write(user: User, operation: Operation, channel: String = "Сайт", target: User? = null,
              recordId: Long? = null, amount: Int? = null, description: String? = null) {
        events.save(Activity(actorId = user.id, actor = user.login, operation = operation, channel = channel,
            target = target?.login, recordId = recordId, amount = amount, description = description))
    }
}

internal fun UserRepository.administrator(request: HttpServletRequest): User =
    webEmployee(request).also { if (it.accessRole != AccessRole.ADMIN) throw ResponseStatusException(HttpStatus.FORBIDDEN) }

data class ActivityFilter(@field:Size(max = 255) val login: String = "", val operation: Operation? = null,
                          val from: LocalDate? = null, val through: LocalDate? = null,
                          @field:Min(0) @field:Max(80000000) val page: Int = 0)
data class ActivityRow(val time: Instant, val actor: String, val label: String, val channel: String,
                       val target: String?, val recordId: String?, val amount: Int?, val description: String?)
data class ActivityPage(val rows: List<ActivityRow>, val pages: Int, val total: Long)
data class ActivitySummary(val accounts: Long, val blocked: Long, val entries: Long, val exports: Long,
                           val operations: Map<String, String>)

@RestController
@RequestMapping("/web/accounts/activity")
class ActivityController(private val users: UserRepository, private val events: ActivityRepository) {
    private val zone = ZoneId.of("Europe/Minsk")

    @GetMapping
    fun summary(request: HttpServletRequest): ActivitySummary {
        users.administrator(request)
        val start = LocalDate.now(zone).atStartOfDay(zone).toInstant()
        return ActivitySummary(users.count(), users.countByBlockedTrue(),
            events.countByOperationAndOccurredAtGreaterThanEqual(Operation.ENTRY, start),
            events.countByOperationAndOccurredAtGreaterThanEqual(Operation.EXPORT, start),
            Operation.entries.associate { it.name to it.label })
    }

    @PostMapping("/search", consumes = ["application/json"])
    fun search(request: HttpServletRequest, @Valid @RequestBody input: ActivityFilter): ActivityPage {
        users.administrator(request)
        if (input.from != null && input.through != null && input.from > input.through)
            throw ResponseStatusException(HttpStatus.BAD_REQUEST)
        val spec = Specification<Activity> { row, _, cb ->
            val tests = mutableListOf<jakarta.persistence.criteria.Predicate>()
            input.login.trim().takeIf { it.isNotEmpty() }?.let {
                tests += cb.or(cb.equal(row.get<String>("actor"), it), cb.equal(row.get<String>("target"), it))
            }
            input.operation?.let { tests += cb.equal(row.get<Operation>("operation"), it) }
            input.from?.let { tests += cb.greaterThanOrEqualTo(row.get("occurredAt"), it.atStartOfDay(zone).toInstant()) }
            input.through?.let { tests += cb.lessThan(row.get("occurredAt"), it.plusDays(1).atStartOfDay(zone).toInstant()) }
            cb.and(*tests.toTypedArray())
        }
        val page = events.findAll(spec, PageRequest.of(input.page, 25, Sort.by("occurredAt","id").descending()))
        return ActivityPage(page.content.map {
            ActivityRow(it.occurredAt, it.actor, it.operation.label, it.channel, it.target,
                it.recordId?.toString(), it.amount, it.description)
        }, page.totalPages, page.totalElements)
    }
}

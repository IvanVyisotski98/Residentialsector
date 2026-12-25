package by.mvd.residential.controller

import by.mvd.residential.model.entity.AccessRole
import by.mvd.residential.model.entity.User
import by.mvd.residential.repository.UserRepository
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size
import org.springframework.data.jpa.domain.Specification
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import java.time.Duration
import java.time.Instant
import java.util.UUID

@Entity
@Table(name = "android_installations", indexes = [Index(columnList = "owner_id,reported_at")])
class AndroidInstallation(
    @Id @Column(length = 60) val installation: String,
    @Column(name = "owner_id", nullable = false) val ownerId: Long,
    @Column(length = 64, nullable = false) var model: String,
    @Column(name = "version_code", nullable = false) var code: Int,
    @Column(name = "version_name", length = 32, nullable = false) var name: String,
    @Column(name = "reported_at", nullable = false) var reportedAt: Instant
)

interface InstallationRepository : JpaRepository<AndroidInstallation, String> {
    fun findByOwnerIdInOrderByReportedAtDesc(ids: Collection<Long>): List<AndroidInstallation>
}

data class InstallationReport(
    val installation: UUID,
    @field:Positive val code: Int,
    @field:Size(max = 32) @field:Pattern(regexp = """\d+(\.\d+){1,3}""") val name: String,
    @field:Size(max = 64) val model: String
)

enum class MobileStatus { CURRENT, OUTDATED, UNKNOWN }
data class PhoneVersion(val model: String, val name: String, val code: Int, val reportedAt: Instant, val status: MobileStatus)
data class MobileInventory(val status: MobileStatus, val phones: List<PhoneVersion>)
data class MobileSummary(val release: String?, val active: Long, val current: Long, val outdated: Long, val unknown: Long,
                         val days: Long)

class InventorySnapshot(val target: AndroidVersion?, val since: Instant) {
    fun forUser(devices: List<AndroidInstallation>): MobileInventory {
        val phones = devices.map {
            val status = when {
                target == null || it.reportedAt < since -> MobileStatus.UNKNOWN
                it.code < target.code -> MobileStatus.OUTDATED
                else -> MobileStatus.CURRENT
            }
            PhoneVersion(it.model, it.name, it.code, it.reportedAt, status)
        }
        val state = when {
            phones.any { it.status == MobileStatus.OUTDATED } -> MobileStatus.OUTDATED
            phones.any { it.status == MobileStatus.CURRENT } -> MobileStatus.CURRENT
            else -> MobileStatus.UNKNOWN
        }
        return MobileInventory(state, phones)
    }

    // Фильтруем до разбиения списка сотрудников на страницы.
    fun matching(status: MobileStatus) = Specification<User> { user, query, cb ->
        fun exists(older: Boolean): jakarta.persistence.criteria.Predicate {
            if (target == null) return cb.disjunction()
            val sub = requireNotNull(query).subquery(Int::class.javaObjectType)
            val phone = sub.from(AndroidInstallation::class.java)
            val conditions = mutableListOf(
                cb.equal(phone.get<Long>("ownerId"), user.get<Long>("id")),
                cb.greaterThanOrEqualTo(phone.get("reportedAt"), since)
            )
            if (older) conditions += cb.lt(phone.get<Int>("code"), target.code)
            return cb.exists(sub.select(cb.literal(1)).where(*conditions.toTypedArray()))
        }
        cb.and(cb.isFalse(user.get("blocked")), cb.notEqual(user.get<AccessRole>("accessRole"), AccessRole.ADMIN),
            when (status) {
                MobileStatus.CURRENT -> cb.and(exists(false), cb.not(exists(true)))
                MobileStatus.OUTDATED -> exists(true)
                MobileStatus.UNKNOWN -> cb.not(exists(false))
            })
    }
}

@Service
class AndroidInventory(private val installs: InstallationRepository, private val users: UserRepository,
                       private val releases: AndroidPackages, private val db: JdbcTemplate) {
    private val window = Duration.ofDays(30)

    fun snapshot() = InventorySnapshot(releases.current(), Instant.now().minus(window))

    @Transactional
    fun report(employee: User, input: InstallationReport) {
        val release = releases.current() ?: throw ResponseStatusException(HttpStatus.CONFLICT)
        if (input.code > release.code || input.code == release.code && input.name != release.name)
            throw ResponseStatusException(HttpStatus.BAD_REQUEST)
        // Идентификатор сотрудника берётся из действующего сеанса, а не с телефона.
        val owner = users.lockById(employee.id) ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED)
        if (owner.blocked || owner.accessVersion != employee.accessVersion || owner.accessRole == AccessRole.ADMIN)
            throw ResponseStatusException(HttpStatus.FORBIDDEN)
        val now = Instant.now()
        val key = "${owner.id}:${input.installation}"
        val model = input.model.filter { it.isLetterOrDigit() || it in " .-_" }.trim().ifBlank { "Android" }
        val previous = installs.findByOwnerIdInOrderByReportedAtDesc(listOf(owner.id))
        val row = previous.firstOrNull { it.installation == key }
        if (row == null) {
            // Ограничиваем историю при переустановках и смене телефонов.
            installs.deleteAll(previous.drop(7))
            installs.save(AndroidInstallation(key, owner.id, model, input.code, input.name, now))
        } else {
            row.code = input.code
            row.name = input.name
            row.model = model
            row.reportedAt = now
        }
    }

    fun phones(ids: List<Long>): Map<Long, List<AndroidInstallation>> =
        if (ids.isEmpty()) emptyMap() else installs.findByOwnerIdInOrderByReportedAtDesc(ids).groupBy { it.ownerId }

    // Один сотрудник в сводке, даже когда у него несколько телефонов.
    fun summary(snapshot: InventorySnapshot): MobileSummary {
        val target = snapshot.target
        return requireNotNull(db.queryForObject("""
            select count(*) as active_count, count(p.oldest) as known_count,
                   count(case when p.oldest < ? then 1 end) as behind_count
            from users u left join (
                select owner_id, min(version_code) as oldest from android_installations
                where reported_at >= ? group by owner_id
            ) p on p.owner_id = u.id
            where u.access_role <> 'ADMIN' and not u.access_blocked
        """.trimIndent(), { row, _ ->
            val total = row.getLong(1)
            val known = if (target == null) 0L else row.getLong(2)
            val behind = row.getLong(3)
            MobileSummary(target?.name, total, known - behind, behind, total - known, window.toDays())
        }, target?.code ?: 0, java.sql.Timestamp.from(snapshot.since)))
    }
}

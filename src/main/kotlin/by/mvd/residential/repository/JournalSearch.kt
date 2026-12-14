package by.mvd.residential.repository

import by.mvd.residential.model.entity.PremisesStatus
import by.mvd.residential.model.entity.SectorLog
import by.mvd.residential.model.entity.AccessRole
import by.mvd.residential.model.entity.User
import by.mvd.residential.model.entity.validAccess
import jakarta.persistence.criteria.CriteriaBuilder
import jakarta.persistence.criteria.Expression
import jakarta.persistence.criteria.Predicate
import jakarta.persistence.criteria.Root
import org.springframework.data.jpa.domain.Specification
import java.time.LocalDate

enum class VisitOrder { NEWEST, OLDEST }

private const val NUMBER = """[0-9]+(?:\s*[а-яёa-z])?(?:[-/][0-9]+[а-яёa-z]?)*"""
private val apartmentAtEnd = Regex("""(?:^|[\s,;])(?:квартира|кв)\.?\s*($NUMBER)$""")
private val houseAtEnd = Regex("""(?:^|[\s,;])(?:(?:дом|д)\.?\s*)?($NUMBER)$""")
private val separators = Regex("""[\s.,;]+""")
private val designators = setOf("ул", "улица", "г", "город")

private data class AddressTerms(val words: List<String>, val house: String?, val apartment: String?) {
    companion object {
        fun parse(input: String): AddressTerms {
            var remaining = input.replace('\u00a0', ' ').trim().lowercase().trimEnd(' ', '.', ',', ';')
            fun takeNumber(pattern: Regex): String? {
                val match = pattern.find(remaining) ?: return null
                remaining = remaining.substring(0, match.range.first).trimEnd(' ', ',', ';')
                return match.groupValues[1].filterNot(Char::isWhitespace)
            }
            val apartment = takeNumber(apartmentAtEnd)
            val house = takeNumber(houseAtEnd)
            val words = remaining.split(separators).filter(String::isNotEmpty)
            val names = words.filterNot(designators::contains)
            return AddressTerms(if (names.isEmpty() && house == null && apartment == null) words else names, house, apartment)
        }
    }
}

private fun CriteriaBuilder.numberField(field: Expression<String>, prefix: String): Expression<String> {
    val compact = function("replace", String::class.java,
        function("replace", String::class.java, lower(field), literal("\u00a0"), literal("")), literal(" "), literal(""))
    return function("regexp_replace", String::class.java, compact, literal("^($prefix)[.]?"), literal(""))
}

private fun addressOrName(root: Root<SectorLog>, cb: CriteriaBuilder, input: String): Predicate {
    val terms = AddressTerms.parse(input)
    val place = cb.lower(cb.concat(cb.concat(cb.concat(root.get<String>("region"), " "),
        cb.concat(root.get<String>("city"), " ")), root.get<String>("street")))
    val parts = terms.words.map { cb.gt(cb.locate(place, it), 0) }.toMutableList()
    terms.house?.let { parts += cb.equal(cb.numberField(root.get("house"), "дом|д"), it) }
    terms.apartment?.let { parts += cb.equal(cb.numberField(root.get("apartment"), "квартира|кв"), it) }
    if (terms.house != null || terms.apartment != null) return cb.and(*parts.toTypedArray())
    val name = cb.gt(cb.locate(cb.lower(root.get("fullName")), input.lowercase()), 0)
    return if (parts.isEmpty()) name else cb.or(name, cb.and(*parts.toTypedArray()))
}

// Предикат применяется до сортировки, подсчёта и пагинации, а также при открытии по ID.
internal fun assignedOfficers(viewer: User, author: Root<User>, cb: CriteriaBuilder): Predicate {
    if (!viewer.validAccess() || viewer.accessRole == AccessRole.ADMIN) return cb.disjunction()
    val filters = mutableListOf(cb.equal(author.get<AccessRole>("accessRole"), AccessRole.OFFICER))
    when (viewer.accessRole) {
        AccessRole.OFFICER -> filters += cb.equal(author.get<Long>("id"), viewer.id)
        AccessRole.DISTRICT_HEAD, AccessRole.REGION -> {
            filters += cb.equal(author.get<String>("accessRegion"), viewer.accessRegion)
            if (viewer.accessRole == AccessRole.DISTRICT_HEAD)
                filters += cb.equal(author.get<String>("accessDistrict"), viewer.accessDistrict)
        }
        else -> Unit
    }
    return cb.and(*filters.toTypedArray())
}

fun visibleTo(viewer: User): Specification<SectorLog> = Specification { root, query, cb ->
    when {
        !viewer.validAccess() || viewer.accessRole == AccessRole.ADMIN -> cb.disjunction()
        viewer.accessRole == AccessRole.OFFICER -> cb.equal(root.get<Long>("ownerId"), viewer.id)
        else -> {
            val owners = query.subquery(Long::class.javaObjectType)
            val author = owners.from(User::class.java)
            owners.select(author.get<Long>("id")).where(assignedOfficers(viewer, author, cb))
            root.get<Long>("ownerId").`in`(owners)
        }
    }
}

fun journalEntries(viewer: User, text: String, status: PremisesStatus?, from: LocalDate?, through: LocalDate?,
                   order: VisitOrder): Specification<SectorLog> = visibleTo(viewer).and(
    matchingEntries(text, status, from, through, order)
)

internal fun matchingEntries(text: String, status: PremisesStatus?, from: LocalDate?, through: LocalDate?,
                             order: VisitOrder): Specification<SectorLog> = Specification { root, query, cb ->
    val filters = mutableListOf<Predicate>()
    val date = root.get<LocalDate>("visitDate")
    if (text.isNotBlank()) filters += addressOrName(root, cb, text.trim())
    if (status != null) filters += cb.equal(cb.coalesce(root.get("premisesStatus"), PremisesStatus.RESIDENTIAL), status)
    if (from != null) filters += cb.greaterThanOrEqualTo(date, from)
    if (through != null) filters += cb.lessThanOrEqualTo(date, through)
    if (query.resultType == SectorLog::class.java) {
        val undated = cb.selectCase<Int>().`when`(cb.isNull(date), 1).otherwise(0)
        query.orderBy(cb.asc(undated), if (order == VisitOrder.NEWEST) cb.desc(date) else cb.asc(date), cb.desc(root.get<Long>("id")))
    }
    cb.and(*filters.toTypedArray())
}

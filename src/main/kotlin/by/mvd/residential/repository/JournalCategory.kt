package by.mvd.residential.repository

import by.mvd.residential.model.entity.PremisesStatus
import by.mvd.residential.model.entity.SectorLog
import by.mvd.residential.model.entity.User
import jakarta.persistence.criteria.Expression
import org.springframework.data.jpa.domain.Specification

enum class JournalCategory { ALL, REGISTERED, RESIDENTIAL, ABANDONED, NOT_ABANDONED, OWNERS, RESIDENTS }

// Категория определяется последней записью автора до применения поиска и периода.
// Счётчик и список используют один и тот же предикат, включая старые записи без статуса.
fun inCategory(viewer: User, category: JournalCategory): Specification<SectorLog> = Specification { row, query, cb ->
    if (category == JournalCategory.ALL) return@Specification cb.conjunction()
    val person = category == JournalCategory.OWNERS || category == JournalCategory.RESIDENTS
    val current = latestRecords(viewer, person).toPredicate(row, query, cb)!!
    val status = cb.coalesce(row.get<PremisesStatus>("premisesStatus"), PremisesStatus.RESIDENTIAL)
    val residential = cb.equal(status, PremisesStatus.RESIDENTIAL)
    val match = when (category) {
        JournalCategory.REGISTERED -> cb.and(residential, cb.isTrue(row.get("isWatchListed")))
        JournalCategory.RESIDENTIAL, JournalCategory.RESIDENTS -> residential
        JournalCategory.ABANDONED -> cb.equal(status, PremisesStatus.ABANDONED)
        JournalCategory.NOT_ABANDONED -> status.`in`(PremisesStatus.RESIDENTIAL, PremisesStatus.VACANT)
        JournalCategory.OWNERS -> cb.isTrue(row.get("hasWeapon"))
        JournalCategory.ALL -> cb.conjunction()
    }
    cb.and(current, match)
}

internal fun latestRecords(viewer: User, person: Boolean): Specification<SectorLog> = Specification { row, query, cb ->
    val latest = query.subquery(Long::class.javaObjectType)
    val log = latest.from(SectorLog::class.java)
    fun key(name: String) = cb.lower(cb.trim(cb.coalesce(log.get<String>(name), "")))
    val group = mutableListOf<Expression<*>>(log.get<Long>("ownerId"))
    val hasKey = if (person) {
        group += key("fullName")
        group += key("birthDate")
        // Без даты рождения однофамильцев по разным адресам не объединяем.
        for (field in listOf("region","city","street","house","apartment")) {
            group += cb.selectCase<String>().`when`(cb.equal(key("birthDate"), ""), key(field)).otherwise("")
        }
        cb.notEqual(key("fullName"), "")
    } else {
        for (field in listOf("region","city","street","house","apartment")) group += key(field)
        cb.notEqual(key("house"), "")
    }
    val authors = latest.subquery(Long::class.javaObjectType)
    val author = authors.from(User::class.java)
    authors.select(author.get<Long>("id")).where(assignedOfficers(viewer, author, cb))
    latest.select(cb.max(log.get<Long>("id")))
        .where(log.get<Long>("ownerId").`in`(authors), hasKey)
        .groupBy(group)
    row.get<Long>("id").`in`(latest)
}

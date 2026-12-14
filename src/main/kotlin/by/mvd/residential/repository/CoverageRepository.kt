package by.mvd.residential.repository

import by.mvd.residential.model.entity.PremisesStatus
import by.mvd.residential.model.entity.SectorLog
import by.mvd.residential.model.entity.User
import jakarta.persistence.EntityManager
import org.springframework.stereotype.Repository

data class AssignmentTotal(val id: Long, val region: String?, val district: String?, val council: String?, val assigned: Int)
data class RecordTotal(val owner: Long, val status: PremisesStatus, val marked: Boolean, val amount: Long)

@Repository
class CoverageRepository(private val em: EntityManager) {
    // Только данные для плана, включая участки без единой записи.
    fun assignments(viewer: User): List<AssignmentTotal> {
        val cb = em.criteriaBuilder
        val query = cb.createTupleQuery()
        val user = query.from(User::class.java)
        val owner = user.get<Long>("id")
        val region = user.get<String>("accessRegion")
        val district = user.get<String>("accessDistrict")
        val council = user.get<String>("accessCouncil")
        val plan = user.get<Int>("totalAssigned")
        query.select(cb.tuple(owner, region, district, council, plan)).where(assignedOfficers(viewer, user, cb))
        return em.createQuery(query).resultList.map {
            AssignmentTotal(it[owner], it[region], it[district], it[council], it[plan] ?: 0)
        }
    }

    // Два групповых запроса независимо от количества регионов. ФИО и адреса остаются в БД.
    fun totals(viewer: User, person: Boolean): List<RecordTotal> {
        val cb = em.criteriaBuilder
        val query = cb.createTupleQuery()
        val log = query.from(SectorLog::class.java)
        val owner = log.get<Long>("ownerId")
        val status = log.get<PremisesStatus>("premisesStatus")
        val flag = log.get<Boolean>(if (person) "hasWeapon" else "isWatchListed")
        val count = cb.count(log)
        query.select(cb.tuple(owner, status, flag, count))
            .where(latestRecords(viewer, person).toPredicate(log, query, cb)!!)
            .groupBy(owner, status, flag)
        return em.createQuery(query).resultList.map {
            RecordTotal(it[owner], it[status] ?: PremisesStatus.RESIDENTIAL, it[flag] == true, it[count])
        }
    }
}

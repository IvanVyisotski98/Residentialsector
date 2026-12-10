package by.mvd.residential.repository

import by.mvd.residential.model.entity.SectorLog
import by.mvd.residential.model.entity.PremisesStatus
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
interface SectorLogRepository : JpaRepository<SectorLog, Long> {
    fun findByIdAndOwnerId(id: Long, ownerId: Long): SectorLog?

    @Query("""select s from SectorLog s where s.ownerId = :owner
        and (:allStatuses = true or coalesce(s.premisesStatus, by.mvd.residential.model.entity.PremisesStatus.RESIDENTIAL) = :status)
        and (locate(lower(:term), lower(s.fullName)) > 0 or
             locate(lower(:term), lower(concat(s.region, ' ', s.city, ' ', s.street, ' ', s.house, ' ', coalesce(s.apartment, '')))) > 0)
        order by s.id desc""")
    fun searchJournal(owner: Long, term: String, allStatuses: Boolean, status: PremisesStatus, pageable: Pageable): Page<SectorLog>

    fun findByOwnerId(ownerId: Long): List<SectorLog>
    fun findByOwnerIdAndClientRequestId(ownerId: Long, clientRequestId: UUID): SectorLog?
    fun findByOwnerIdAndFullNameContainingIgnoreCase(ownerId: Long, name: String): List<SectorLog>

    @Modifying
    @Query("delete from SectorLog s where s.id = :id and s.ownerId = :ownerId")
    fun deleteOwned(id: Long, ownerId: Long): Int
}

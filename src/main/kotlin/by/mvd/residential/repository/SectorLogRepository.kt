package by.mvd.residential.repository

import by.mvd.residential.model.entity.SectorLog
import by.mvd.residential.model.entity.RecordRemoval
import org.springframework.data.jpa.repository.JpaSpecificationExecutor
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
interface SectorLogRepository : JpaRepository<SectorLog, Long>, JpaSpecificationExecutor<SectorLog> {
    fun findByIdAndOwnerId(id: Long, ownerId: Long): SectorLog?

    fun existsByOwnerId(ownerId: Long): Boolean
    fun findByOwnerId(ownerId: Long): List<SectorLog>
    fun findByOwnerIdAndClientRequestId(ownerId: Long, clientRequestId: UUID): SectorLog?
    fun findByOwnerIdAndFullNameContainingIgnoreCase(ownerId: Long, name: String): List<SectorLog>

    @Modifying
    @Query("delete from SectorLog s where s.id = :id and s.ownerId = :ownerId")
    fun deleteOwned(id: Long, ownerId: Long): Int
}

@Repository
interface RemovalRepository : JpaRepository<RecordRemoval, Long> {
    fun findByOwnerIdAndRequestId(ownerId: Long, requestId: UUID): RecordRemoval?
}

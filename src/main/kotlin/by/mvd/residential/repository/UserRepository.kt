package by.mvd.residential.repository

import by.mvd.residential.model.entity.User
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.JpaSpecificationExecutor
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Lock
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.Query
import org.springframework.transaction.annotation.Transactional
import org.springframework.stereotype.Repository

@Repository
interface UserRepository : JpaRepository<User, Long>, JpaSpecificationExecutor<User> {
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update User u set u.accessVersion = u.accessVersion + 1 where u.id = :id and u.accessVersion = :version")
    fun renewSessions(id: Long, version: Long): Int

    fun countByBlockedTrue(): Long

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""update User u set u.accessRole = :role, u.accessRegion = :region, u.accessDistrict = :district,
        u.accessUnit = :unit, u.accessCouncil = :council, u.entryEnabled = :entry, u.exportEnabled = :export,
        u.accessVersion = u.accessVersion + 1 where u.id = :id""")
    fun changeAccess(id: Long, role: by.mvd.residential.model.entity.AccessRole, region: String?, district: String?,
                     unit: String, council: String?, entry: Boolean, export: Boolean): Int

    fun findByLogin(login: String): User?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    fun lockById(id: Long): User?

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update User u set u.totalAssigned = :total where u.id = :id")
    fun changePopulation(id: Long, total: Int): Int

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update User u set u.blocked = :blocked, u.accessVersion = u.accessVersion + 1 where u.id = :id")
    fun changeBlocked(id: Long, blocked: Boolean): Int

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update User u set u.accessCouncil = :council where u.id = :id")
    fun changeCouncil(id: Long, council: String?): Int

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""update User u set u.accessUnit = :unit, u.accessRegion = :region, u.accessDistrict = :district
        where u.id = :id and u.accessUnit is null and u.accessRegion is null and u.accessDistrict is null""")
    fun assignLegacyOfficer(id: Long, unit: String, region: String, district: String): Int

    fun findFirst50ByPasswordHashIsNullOrderByIdAsc(): List<User>

    @Transactional
    @Modifying
    @Query("""update User u set u.passwordHash = :hash, u.legacyPassword = ''
              where u.id = :id and u.passwordHash is null and u.legacyPassword = :oldPassword""")
    fun replaceLegacyPassword(id: Long, oldPassword: String, hash: String): Int
}

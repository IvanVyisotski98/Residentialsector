package by.mvd.residential.repository

import by.mvd.residential.model.entity.ApiSession
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface ApiSessionRepository : JpaRepository<ApiSession, String> {
    @Query("""select s from ApiSession s, User u where u.id=s.userId and s.accessVersion=u.accessVersion
        and u.blocked=false and s.expiresAt > :time and (:owner is null or s.userId=:owner)""")
    fun active(time: Instant, owner: Long?): List<ApiSession>

    fun findByDeviceRef(deviceRef: String): ApiSession?

    @Modifying
    @Query("delete from ApiSession s where s.expiresAt <= :now")
    fun deleteExpired(now: Instant): Int

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ApiSession s where s.tokenHash = :key")
    fun deleteToken(key: String): Int
}

package by.mvd.residential.repository

import by.mvd.residential.model.entity.ApiSession
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface ApiSessionRepository : JpaRepository<ApiSession, String> {
    @Modifying
    @Query("delete from ApiSession s where s.expiresAt <= :now")
    fun deleteExpired(now: Instant): Int

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ApiSession s where s.tokenHash = :key")
    fun deleteToken(key: String): Int
}

package by.mvd.residential.repository

import by.mvd.residential.model.entity.EmployeeFactor
import by.mvd.residential.model.entity.SecurityNotice
import jakarta.persistence.LockModeType
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface FactorRepository : JpaRepository<EmployeeFactor, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from EmployeeFactor f where f.userId = :id")
    fun forUpdate(id: Long): EmployeeFactor?
}

interface NoticeRepository : JpaRepository<SecurityNotice, Long> {
    fun countByReviewedAtIsNull(): Long
    fun findByReviewedAtIsNullOrderByOccurredAtDescIdDesc(page: Pageable): List<SecurityNotice>
    fun findByReviewedAtIsNotNullOrderByOccurredAtDescIdDesc(page: Pageable): List<SecurityNotice>
    fun existsBySubjectAndReasonAndOccurredAtAfter(subject: String, reason: String, time: Instant): Boolean
}

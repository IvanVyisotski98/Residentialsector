package by.mvd.residential.model.entity

import jakarta.persistence.*
import java.time.Instant

@Entity
@Table(name = "employee_factors")
class EmployeeFactor(
    @Id val userId: Long,
    @Column(nullable = false) var sealedKey: String,
    @Column(nullable = false, length = 1024) var recoveryHashes: String,
    @Column(nullable = false) var lastStep: Long
)

@Entity
@Table(name = "security_notices", indexes = [Index(columnList = "occurred_at")])
class SecurityNotice(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) val id: Long = 0,
    @Column(name = "occurred_at", nullable = false) val occurredAt: Instant = Instant.now(),
    @Column(nullable = false) val subject: String,
    @Column(nullable = false) val reason: String,
    var reviewedAt: Instant? = null,
    var reviewedBy: String? = null
)

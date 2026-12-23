package by.mvd.residential.model.entity

import org.hibernate.annotations.ColumnDefault
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "api_sessions", indexes = [Index(columnList = "expires_at")])
class ApiSession(
    @Id @Column(length = 64)
    val tokenHash: String,
    @Column(nullable = false)
    val userId: Long,
    @Column(name = "expires_at", nullable = false)
    val expiresAt: Instant,
    @ColumnDefault("0")
    @Column(name = "access_version", nullable = false)
    val accessVersion: Long = 0,
    @Column(name = "device_ref", length = 36)
    var deviceRef: String? = null,
    @Column(name = "device_label", length = 80)
    val deviceLabel: String? = null,
    @Column(name = "issued_at")
    val issuedAt: Instant? = null
)

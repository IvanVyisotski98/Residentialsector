package by.mvd.residential.model.entity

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
    @Column(name = "access_version", nullable = false, columnDefinition = "bigint default 0")
    val accessVersion: Long = 0
)

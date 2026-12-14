package by.mvd.residential.model.entity

import jakarta.persistence.*
import java.time.Instant
import java.util.UUID

// Квитанция не содержит содержимого карточки. Повтор старого POST не восстанавливает запись.
@Entity
@Table(name = "record_removals", uniqueConstraints = [
    UniqueConstraint(name = "uk_removed_owner_request", columnNames = ["owner_id", "request_id"])
])
data class RecordRemoval(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) val id: Long = 0,
    @Column(name = "record_id", nullable = false) val recordId: Long = 0,
    @Column(name = "owner_id", nullable = false) val ownerId: Long = 0,
    @Column(name = "admin_id", nullable = false) val adminId: Long = 0,
    @Column(name = "request_id") val requestId: UUID? = null,
    @Column(name = "removed_at", nullable = false) val removedAt: Instant = Instant.now(),
    @Column(name = "citizen_only", nullable = false) val citizenOnly: Boolean = false
)

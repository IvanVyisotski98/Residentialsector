package by.mvd.residential.model.entity

import jakarta.persistence.*
import com.fasterxml.jackson.annotation.JsonIgnore
import by.mvd.residential.model.parseVisitDate
import java.time.LocalDate
import java.util.UUID

enum class PremisesStatus { RESIDENTIAL, VACANT, ABANDONED }
enum class CitizenSex { MALE, FEMALE }

@Entity
@Table(name = "sector_logs", uniqueConstraints = [
    UniqueConstraint(name = "uk_sector_log_owner_request", columnNames = ["owner_id", "owner_request_id"])
])
data class SectorLog(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0,

    val region: String = "",
    val city: String = "",
    val street: String = "",
    val house: String = "",
    val date: String = "",
    val fullName: String = "",
    val birthDate: String = "",
    val phone: String = "",
    val workPlace: String = "",
    val hasWeapon: Boolean = false,
    val residentsInfo: String = "",
    val notes: String = "",
    val isWatchListed: Boolean = false,

    @Column(name = "user_id")
    val userId: Long = 0,

    @Column(name = "owner_request_id")
    val clientRequestId: UUID? = null,

    // Исторический user_id задавал клиент. Только owner_id устанавливается по сессии.
    @get:JsonIgnore
    @Column(name = "owner_id", updatable = false)
    val ownerId: Long? = null,
    @Enumerated(EnumType.STRING)
    val premisesStatus: PremisesStatus? = null,
    @Enumerated(EnumType.STRING)
    val sex: CitizenSex? = null,
    val apartment: String? = null
) {
    @get:JsonIgnore
    @Column(name = "visit_date")
    var visitDate: LocalDate? = null
        protected set

    @PrePersist
    @PreUpdate
    private fun updateVisitDate() {
        visitDate = parseVisitDate(date)
    }
}

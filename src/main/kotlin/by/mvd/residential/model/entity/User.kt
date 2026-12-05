package by.mvd.residential.model.entity

import jakarta.persistence.*

@Entity
@Table(name = "users")
data class User(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0,

    @Column(unique = true, nullable = false)
    val login: String = "",

    @Column(name = "password", nullable = false, updatable = false)
    val legacyPassword: String = "",

    @Column(name = "password_hash", updatable = false)
    val passwordHash: String? = null,

    val fullName: String = "",
    val districtId: Long = 0,

    // Профиль участкового. Nullable: при ddl-auto=update столбцы
    // добавляются в уже заполненную таблицу users.
    @Column(name = "officer_rank")
    val rank: String? = null,

    @Column(name = "officer_position")
    val position: String? = null,

    @Column(name = "department")
    val department: String? = null,

    @Column(name = "total_assigned")
    val totalAssigned: Int? = null
)

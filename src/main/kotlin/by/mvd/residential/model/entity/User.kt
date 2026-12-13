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
    val totalAssigned: Int? = null,

    // Роль и территория не входят в редактируемый профиль.
    @Enumerated(EnumType.STRING)
    @Column(name = "access_role", nullable = false, columnDefinition = "varchar(32) default 'OFFICER'", updatable = false)
    val accessRole: AccessRole = AccessRole.OFFICER,

    @Column(name = "access_region", length = 120, updatable = false)
    val accessRegion: String? = null,
    @Column(name = "access_district", length = 120, updatable = false)
    val accessDistrict: String? = null,
    @Column(name = "access_unit", length = 160, updatable = false)
    val accessUnit: String? = null,

    @Column(name = "access_blocked", nullable = false, columnDefinition = "boolean default false", updatable = false)
    val blocked: Boolean = false,
    @Column(name = "access_version", nullable = false, columnDefinition = "bigint default 0", updatable = false)
    val accessVersion: Long = 0
)

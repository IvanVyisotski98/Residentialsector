package by.mvd.residential.model.entity

import jakarta.persistence.*
import java.time.Instant

enum class Operation(val label: String) {
    LOGIN("Вход"), SESSION_END("Выход"), ENTRY("Добавлена запись"),
    ENTRY_DENIED("Ввод запрещён"), SYNC("Журнал выдан телефону"),
    EXPORT("Сформирован Excel"), EXPORT_DENIED("Выгрузка запрещена"),
    CREATED("Создан сотрудник"), ACCESS("Изменены права"), BLOCK("Блокировка"),
    UNBLOCK("Разблокировка"), COUNCIL("Изменён сельсовет"),
    POPULATION("Изменена численность"), CLEAR("Очищены сведения о гражданине"),
    REMOVE("Удалена запись")
}

@Entity
@Table(name = "journal_activity", indexes = [
    Index(name = "activity_actor_idx", columnList = "actor_id, occurred_at"),
    Index(name = "activity_operation_idx", columnList = "operation, occurred_at"),
    Index(name = "activity_date_idx", columnList = "occurred_at")
])
class Activity(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) val id: Long = 0,
    @Column(name = "occurred_at", nullable = false) val occurredAt: Instant = Instant.now(),
    @Column(name = "actor_id", nullable = false) val actorId: Long,
    @Column(nullable = false) val actor: String,
    @Enumerated(EnumType.STRING) @Column(nullable = false) val operation: Operation,
    @Column(nullable = false) val channel: String,
    val target: String? = null,
    val recordId: Long? = null,
    val amount: Int? = null,
    val description: String? = null
)

package by.mvd.residential.model.entity

enum class AccessRole(val label: String) {
    ADMIN("Администратор"),
    MINISTRY("Сотрудник МВД"),
    REGION("Сотрудник области"),
    DISTRICT_HEAD("Начальник района"),
    OFFICER("Участковый");

    val supervisor: Boolean get() = this == MINISTRY || this == REGION || this == DISTRICT_HEAD
}

fun User.validAccess(): Boolean = !blocked && when (accessRole) {
    AccessRole.REGION -> !accessRegion.isNullOrBlank()
    AccessRole.DISTRICT_HEAD -> !accessRegion.isNullOrBlank() && !accessDistrict.isNullOrBlank()
    else -> true
}

fun User.scopeLabel(): String = when (accessRole) {
    AccessRole.ADMIN -> "Управление сотрудниками"
    AccessRole.MINISTRY -> "Все подразделения"
    AccessRole.REGION -> accessRegion.orEmpty()
    AccessRole.DISTRICT_HEAD -> listOfNotNull(accessRegion, accessDistrict).joinToString(" · ")
    AccessRole.OFFICER -> "Мой участок"
}

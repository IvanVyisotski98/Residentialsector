package by.mvd.residential.dto

data class DashboardStats(
    val totalResidents: Int,
    val totalApartments: Int,
    val totalPritons: Int,
    val percent: Int,
    val supportsPremisesDetails: Boolean = true
)

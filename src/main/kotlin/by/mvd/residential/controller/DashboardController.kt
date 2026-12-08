package by.mvd.residential.controller

import by.mvd.residential.dto.DashboardStats
import by.mvd.residential.config.CURRENT_USER
import by.mvd.residential.model.entity.User
import by.mvd.residential.model.entity.PremisesStatus
import by.mvd.residential.repository.SectorLogRepository
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/api/dashboard", "/api/me/dashboard")
@CrossOrigin(origins = ["*"])
class DashboardController(private val repository: SectorLogRepository) {

    @GetMapping
    fun getStats(@RequestAttribute(CURRENT_USER) user: User): DashboardStats {
        val logs = repository.findByOwnerId(user.id)

        val residential = logs.filter { it.premisesStatus == null || it.premisesStatus == PremisesStatus.RESIDENTIAL }
        val totalResidents = residential.size
        val latestPremises = logs.filter { it.house.isNotBlank() }.sortedByDescending { it.id }
            .distinctBy { log -> listOf(log.region, log.city, log.street, log.house, log.apartment.orEmpty()).map { it.trim().lowercase() } }
        val occupied = latestPremises.filter { it.premisesStatus == null || it.premisesStatus == PremisesStatus.RESIDENTIAL }
        val totalApartments = occupied.size
        val totalPritons = occupied.count { it.isWatchListed }
        val assigned = user.totalAssigned ?: 0
        val percent = if (assigned > 0) (totalResidents * 100L / assigned).coerceAtMost(100).toInt() else 0

        return DashboardStats(
            totalResidents = totalResidents,
            totalApartments = totalApartments,
            totalPritons = totalPritons,
            percent = percent
        )
    }
}

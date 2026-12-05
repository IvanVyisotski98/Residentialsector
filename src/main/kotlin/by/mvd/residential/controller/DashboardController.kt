package by.mvd.residential.controller

import by.mvd.residential.dto.DashboardStats
import by.mvd.residential.config.CURRENT_USER
import by.mvd.residential.model.entity.User
import by.mvd.residential.repository.SectorLogRepository
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/api/dashboard", "/api/me/dashboard")
@CrossOrigin(origins = ["*"])
class DashboardController(private val repository: SectorLogRepository) {

    @GetMapping
    fun getStats(@RequestAttribute(CURRENT_USER) user: User): DashboardStats {
        val logs = repository.findByOwnerId(user.id)

        val totalResidents = logs.size
        val totalApartments = logs.asSequence()
            .filter { it.house.isNotBlank() }
            .map { listOf(it.region.trim(), it.city.trim(), it.street.trim(), it.house.trim()) }
            .toSet().size
        val totalPritons = logs.count { it.isWatchListed }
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

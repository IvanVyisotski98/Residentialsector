package by.mvd.residential.controller

import by.mvd.residential.model.Territories
import by.mvd.residential.model.entity.*
import by.mvd.residential.repository.*
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException

data class Coverage(
    val name: String, val assigned: Long, val covered: Long, val residents: Long, val missing: Int,
    val officers: Int, val children: List<Coverage> = emptyList()
) {
    val percent: Double? get() = if (assigned == 0L) null else
        (covered.coerceAtMost(assigned) * 1000L / assigned) / 10.0
}

data class Overview(val coverage: Coverage, val counts: Map<JournalCategory, Long>, val vacant: Long)

private data class Section(val region: String, val district: String, val council: String?, val assigned: Int, val residents: Long)

private fun coverage(name: String, sections: List<Section>, children: List<Coverage> = emptyList()): Coverage {
    val planned = sections.filter { it.assigned > 0 }
    return Coverage(name, planned.sumOf { it.assigned.toLong() }, planned.sumOf { it.residents },
        sections.sumOf { it.residents }, sections.size - planned.size, sections.size, children)
}

private fun districtCoverage(region: String, name: String, sections: List<Section>): Coverage {
    val councils = Territories.councils(region, name)
    if (councils.isEmpty()) return coverage(name, sections)
    val byCouncil = sections.groupBy { it.council?.takeIf(councils::contains) }
    val children = councils.map { coverage(it, byCouncil[it].orEmpty()) }.toMutableList()
    byCouncil[null]?.let { children.add(coverage("Без привязки к сельсовету", it)) }
    return coverage(name, sections, children)
}

private fun regionCoverage(name: String, sections: List<Section>): Coverage {
    val byDistrict = sections.groupBy { it.district }
    val districts = Territories.regions[name].orEmpty().toSet() + byDistrict.keys.sorted()
    return coverage(name, sections, districts.map { districtCoverage(name, it, byDistrict[it].orEmpty()) })
}

@RestController
class CoverageController(private val users: UserRepository, private val coverage: CoverageService) {
    @GetMapping("/web/overview")
    fun overview(request: HttpServletRequest): Overview = coverage.forViewer(users.webEmployee(request))
}

@Service
class CoverageService(private val repository: CoverageRepository, private val logs: SectorLogRepository) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun forViewer(viewer: User): Overview {
        if (viewer.accessRole == AccessRole.ADMIN) throw ResponseStatusException(HttpStatus.FORBIDDEN)
        val people = repository.totals(viewer, person = true)
        val homes = repository.totals(viewer, person = false)
        val occupied = homes.filter { it.status == PremisesStatus.RESIDENTIAL }
        val residents = people.filter { it.status == PremisesStatus.RESIDENTIAL }.groupBy { it.owner }
        val sections = repository.assignments(viewer).map {
            val region = Territories.region(it.region)
            Section(region, Territories.district(region, it.district), it.council, it.assigned,
                residents[it.id].orEmpty().sumOf { group -> group.amount })
        }
        val total = when (viewer.accessRole) {
            AccessRole.MINISTRY -> {
                val byRegion = sections.groupBy { it.region }
                val regions = Territories.regions.keys + byRegion.keys.sorted()
                coverage("Республика Беларусь", sections, regions.map { regionCoverage(it, byRegion[it].orEmpty()) })
            }
            AccessRole.REGION -> regionCoverage(Territories.region(viewer.accessRegion), sections)
            AccessRole.DISTRICT_HEAD -> {
                val region = Territories.region(viewer.accessRegion)
                districtCoverage(region, Territories.district(region, viewer.accessDistrict), sections)
                    .copy(name = viewer.scopeLabel())
            }
            else -> coverage(viewer.scopeLabel(), sections)
        }
        val residential = occupied.sumOf { it.amount }
        val vacant = homes.filter { it.status == PremisesStatus.VACANT }.sumOf { it.amount }
        return Overview(total, mapOf(
            JournalCategory.ALL to logs.count(visibleTo(viewer)),
            JournalCategory.REGISTERED to occupied.filter { it.marked }.sumOf { it.amount },
            JournalCategory.RESIDENTIAL to residential,
            JournalCategory.ABANDONED to homes.filter { it.status == PremisesStatus.ABANDONED }.sumOf { it.amount },
            JournalCategory.NOT_ABANDONED to residential + vacant,
            JournalCategory.OWNERS to people.filter { it.marked }.sumOf { it.amount },
            JournalCategory.RESIDENTS to total.residents
        ), vacant)
    }
}

package by.mvd.residential.config

import by.mvd.residential.controller.ActivityRepository
import by.mvd.residential.controller.CoverageService
import by.mvd.residential.model.entity.*
import by.mvd.residential.repository.UserRepository
import org.slf4j.LoggerFactory
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

// Разовая корректировка плана учебного участка. Численность другого участка не затрагивается.
@Component
class KrugloeTrainingPlan(
    private val tx: TransactionTemplate, private val users: UserRepository,
    private val events: ActivityRepository, private val reports: CoverageService
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @EventListener(ApplicationReadyEvent::class)
    fun onReady() {
        val commit = System.getenv("RENDER_GIT_COMMIT") ?: return
        val flag = System.getenv("JOURNAL_PRESENTATION_ONCE") ?: return
        if (flag.substringBefore(':') != "plan-" + commit || commit.isBlank() ||
            System.getenv("RENDER_EXTERNAL_HOSTNAME") != "residentialsector.onrender.com" ||
            (flag.substringAfter(':').toLongOrNull() ?: 0L) - Instant.now().epochSecond !in 1L..1800L) return
        try {
            log.info("KRUGLOE_DEMO committed {}", runOnce())
        } catch (e: Exception) {
            log.error("KRUGLOE_DEMO rolled back {}", e.javaClass.simpleName)
        }
    }

    internal fun runOnce(): String = checkNotNull(tx.execute {
        val region = "Могилёвская область"
        val district = "Круглянский район"
        val staff = users.findAll()
        val districtStaff = staff.filter { it.accessRegion == region && it.accessDistrict == district }
        val officer = districtStaff.single { it.accessRole == AccessRole.OFFICER }
        val head = districtStaff.first { it.accessRole == AccessRole.DISTRICT_HEAD && !it.blocked }
        val province = staff.first { it.accessRole == AccessRole.REGION && it.accessRegion == region && !it.blocked }
        val ministry = staff.first { it.accessRole == AccessRole.MINISTRY && !it.blocked }
        val current = checkNotNull(users.lockById(officer.id))
        val before = reports.forViewer(head).coverage
        val campaign = "План Круглое · 25.12.26"
        if (current.blocked || before.officers != 1 || before.residents != 72L ||
            (current.totalAssigned ?: 0) != 0 || before.assigned != 0L ||
            events.exists { root, _, cb -> cb.equal(root.get<String>("channel"), campaign) }) {
            return@execute "unchanged total=${before.assigned} residents=${before.residents} sections=${before.officers}"
        }
        check(users.changePopulation(current.id, 100) == 1)
        events.save(Activity(actorId=0L,actor="Система",operation=Operation.POPULATION,channel=campaign,
            target=current.login,amount=100,description="Учебная численность жителей Круглянского района"))
        val local = reports.forViewer(head).coverage
        val area = reports.forViewer(province).coverage
        val national = reports.forViewer(ministry).coverage
        check(local.assigned == 100L && local.percent == 72.0 && area.percent != null)
        check(area.children.single { it.name == district }.percent == local.percent)
        "total=${local.assigned} district=${local.percent} region=${area.percent} country=${national.percent} " +
            "districtResidents=${local.residents} regionResidents=${area.residents} countryCovered=${national.covered} countryPlan=${national.assigned}"
    })
}

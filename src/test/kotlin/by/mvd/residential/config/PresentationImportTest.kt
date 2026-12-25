package by.mvd.residential.config

import by.mvd.residential.controller.CoverageService
import by.mvd.residential.model.entity.*
import by.mvd.residential.repository.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import by.mvd.residential.controller.JournalSearch
import by.mvd.residential.controller.JournalReader
import by.mvd.residential.controller.ReviewController
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertNotNull

@SpringBootTest
@ActiveProfiles("dev")
@Transactional
class PresentationImportTest {
    @Autowired lateinit var job: PresentationImport
    @Autowired lateinit var users: UserRepository
    @Autowired lateinit var logs: SectorLogRepository
    @Autowired lateinit var receipts: RemovalRepository
    @Autowired lateinit var coverage: CoverageService
    @Autowired lateinit var journal: JournalReader
    @Autowired lateinit var review: ReviewController

    @Test
    fun onceOnlyRespectScopeAndKeepPlans() {
        val east = "Могилёвская область"
        val district = "Круглянский район"
        fun add(login:String, role:AccessRole, region:String?=null, area:String?=null, plan:Int?=null) =
            users.saveAndFlush(User(login=login,fullName="Учебный пример",passwordHash="test",accessRole=role,
                accessRegion=region,accessDistrict=area,totalAssigned=plan))
        add("video-admin",AccessRole.ADMIN)
        val country=add("video-mvd",AccessRole.MINISTRY)
        val regional=add("video-region",AccessRole.REGION,east)
        val local=add("video-district",AccessRole.DISTRICT_HEAD,east,district)
        val officer=add("video-a",AccessRole.OFFICER,east,district,100)
        add("video-b",AccessRole.OFFICER,east,"Могилёвский район",200)
        add("video-c",AccessRole.OFFICER)
        val before=users.findAll().toSet()
        val key=UUID.randomUUID()
        val previous=logs.saveAndFlush(SectorLog(ownerId=officer.id,clientRequestId=key,fullName="Старый пример"))
        logs.saveAndFlush(SectorLog(ownerId=null))
        val report=job.replace()
        assertTrue(report.contains("old=2 receipts=1"))
        assertEquals(before,users.findAll().toSet())
        assertEquals(previous.id,receipts.findByOwnerIdAndRequestId(officer.id,key)?.recordId)
        val c=coverage.forViewer(country)
        val r=coverage.forViewer(regional)
        val l=coverage.forViewer(local)
        assertEquals(82L,l.coverage.residents)
        assertEquals(194L,r.coverage.residents)
        assertEquals(281L,c.coverage.residents)
        assertEquals(300L,c.coverage.assigned)
        assertEquals(1,c.coverage.missing)
        for ((viewer, scope) in listOf(country to c, regional to r, local to l)) {
            assertEquals(scope,review.overview(viewer).overview)
            for ((category, count) in scope.counts) {
                val query=JournalSearch(category=category)
                val results=journal.search(viewer, query)
                assertEquals(count,results.total)
                assertEquals(results,review.search(viewer,query))
            }
            assertEquals(scope.vacant, journal.search(viewer,
                JournalSearch(category=JournalCategory.NOT_ABANDONED, status=PremisesStatus.VACANT)).total)
            assertTrue(journal.search(viewer,
                JournalSearch(query="Яснопольский",category=JournalCategory.OWNERS)).total > 0)
            assertTrue(scope.vacant > 0)
            assertTrue(scope.counts.values.all { it > 0 })
            assertEquals(scope.counts.getValue(JournalCategory.RESIDENTIAL)+scope.vacant,
                scope.counts[JournalCategory.NOT_ABANDONED])
        }
        val fresh=logs.findByOwnerId(officer.id)
        assertTrue(fresh.all { it.notes.startsWith("Учебный пример.") && it.visitDate != null })
        assertTrue(fresh.filter { it.premisesStatus!=PremisesStatus.RESIDENTIAL }
            .all { it.fullName.isEmpty() && !it.isWatchListed && !it.hasWeapon })
        assertTrue(fresh.any { it.fullName.startsWith("Яснопольский") && it.hasWeapon })
        val extra=logs.saveAndFlush(SectorLog(ownerId=officer.id))
        assertEquals("already applied",job.replace())
        assertNotNull(logs.findByIdAndOwnerId(extra.id,officer.id))
        println("LOCAL_SAMPLE $report")
    }
}

package by.mvd.residential.controller

import by.mvd.residential.model.entity.*
import by.mvd.residential.repository.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import kotlin.test.assertEquals

@SpringBootTest
@Transactional
@ActiveProfiles("dev")
class PlanCheckTest {
    @Autowired lateinit var users: UserRepository
    @Autowired lateinit var logs: SectorLogRepository
    @Autowired lateinit var coverage: CoverageService
    @Autowired lateinit var review: ReviewController
    @Autowired lateinit var plan: by.mvd.residential.config.KrugloeTrainingPlan
    @Test fun demo() {
        val area="Могилёвская область"
        val district="Круглянский район"
        fun add(login:String, role:AccessRole, region:String?=area, town:String?=district, total:Int?=null)=
            users.saveAndFlush(User(login=login,fullName="Учебный пример",passwordHash="test",accessRegion=region,accessDistrict=town,accessRole=role,totalAssigned=total))
        val country=add("country",AccessRole.MINISTRY,null,null)
        val province=add("region",AccessRole.REGION,area,null)
        val head=add("head",AccessRole.DISTRICT_HEAD)
        val owner=add("owner",AccessRole.OFFICER)
        val other=add("other",AccessRole.OFFICER,null,null,1000)
        fun residents(who:User,n:Int) = logs.saveAllAndFlush((1..n).map { SectorLog(ownerId=who.id, fullName="Пример $it", house=it.toString(), premisesStatus=PremisesStatus.RESIDENTIAL) })
        residents(owner,72)
        residents(other,560)
        assertEquals(null,coverage.forViewer(head).coverage.percent)
        assertEquals(56.0,coverage.forViewer(country).coverage.percent)
        val report=plan.runOnce()
        println(report)
        check(report.startsWith("total=100 district=72.0 region=72.0 country=57.4"))
        check(plan.runOnce().startsWith("unchanged"))
        for(viewer in listOf(province,head)) {
            val result=coverage.forViewer(viewer)
            assertEquals(72.0,result.coverage.percent)
            assertEquals(result,review.overview(viewer).overview)
            assertEquals(0,result.coverage.missing)
            assertEquals(100L,result.coverage.assigned)
        }
        assertEquals(57.4,coverage.forViewer(country).coverage.percent)
        assertEquals(1000,users.findById(other.id).get().totalAssigned)
        assertEquals(632L,logs.count())
    }
}

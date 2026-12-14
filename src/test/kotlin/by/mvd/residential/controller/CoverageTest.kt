package by.mvd.residential.controller

import by.mvd.residential.model.Territories
import by.mvd.residential.model.entity.*
import by.mvd.residential.repository.SectorLogRepository
import by.mvd.residential.repository.UserRepository
import by.mvd.residential.security.PasswordHasher
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType.APPLICATION_JSON
import org.springframework.mock.web.MockHttpSession
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.*
import org.springframework.transaction.annotation.Transactional
import kotlin.test.assertEquals

@SpringBootTest
@ActiveProfiles("dev")
@AutoConfigureMockMvc
@Transactional
class CoverageTest {
    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var users: UserRepository
    @Autowired lateinit var logs: SectorLogRepository
    @Autowired lateinit var passwords: PasswordHasher
    private val region = "Могилёвская область"
    private val district = "Круглянский район"
    private lateinit var officer: User

    @BeforeEach
    fun setup() {
        val hash = passwords.encode("sample")
        fun employee(login: String, role: AccessRole, assigned: Int? = null, area: String? = region, town: String? = district) =
            users.save(User(login = login, fullName = "Имя", passwordHash = hash, position = "Инспектор", accessRole = role,
                accessRegion = area, accessDistrict = town, totalAssigned = assigned))
        employee("national",AccessRole.MINISTRY)
        employee("province",AccessRole.REGION)
        employee("head",AccessRole.DISTRICT_HEAD)
        employee("manager",AccessRole.ADMIN)
        officer = employee("first",AccessRole.OFFICER,2)
        val second = employee("second",AccessRole.OFFICER,8, town = "Быховский район")
        val minsk = employee("capital",AccessRole.OFFICER,10,"г. Минск","Заводской район")
        val none = employee("unassigned",AccessRole.OFFICER,null,null,null)
        val original = SectorLog(ownerId = officer.id, fullName = "Петров Пётр", birthDate = "01.01.1990",
            house = "12", street = "Садовая", isWatchListed = true, hasWeapon = true)
        logs.save(original)
        logs.save(original.copy(id = 0, house = "12 ", street = "садовая"))
        logs.save(original.copy(id = 0, house = "12", fullName = "Иванова", birthDate = "01.01.1980",hasWeapon = false))
        logs.save(SectorLog(ownerId = officer.id, street = "Садовая", house = "12", apartment = "4", premisesStatus = PremisesStatus.VACANT))
        logs.save(SectorLog(ownerId = officer.id, house = "15", premisesStatus = PremisesStatus.ABANDONED, isWatchListed = true))
        logs.save(SectorLog(ownerId = second.id,fullName = "Павлов",house = "8"))
        logs.save(SectorLog(ownerId = minsk.id,fullName = "Орлов",house = "9"))
        logs.save(SectorLog(ownerId = none.id,fullName = "Сидоров",house = "10"))
        logs.save(SectorLog(userId = officer.id,fullName = "Не назначен",house = "17"))
        logs.flush()
    }

    private fun login(name: String): MockHttpSession = mvc.post("/web/session") {
        header("X-Journal-Request","1"); contentType = APPLICATION_JSON
        content = """{"login":"$name","password":"sample"}"""
    }.andExpect { status { isOk() }; jsonPath("$.position") { value("Инспектор") } }
        .andReturn().request.getSession(false) as MockHttpSession

    private fun report(name: String) = mvc.get("/web/overview") {
        session = login(name); header("X-Journal-Request","1")
    }
    private fun search(current: MockHttpSession, body: String) = mvc.post("/web/records/search") {
        session = current; header("X-Journal-Request","1"); contentType = APPLICATION_JSON; content = body
    }

    @Test
    fun completeTerritoriesAndWeightedCoverage() {
        assertEquals(listOf(16,21,21,17,22,21,9), Territories.regions.values.map { it.distinct().size })
        report("national").andExpect {
            status { isOk() }
            jsonPath("$.coverage.assigned") { value(20) }
            jsonPath("$.coverage.residents") { value(5) }
            jsonPath("$.coverage.covered") { value(4) }
            jsonPath("$.coverage.percent") { value(20.0) }
            jsonPath("$.coverage.missing") { value(1) }
            jsonPath("$.coverage.children.length()") { value(8) }
            jsonPath("$.coverage.children[4].name") { value("Минская область") }
            jsonPath("$.coverage.children[4].assigned") { value(0) }
            jsonPath("$.coverage.children[5].percent") { value(30.0) }
            jsonPath("$.coverage.children[6].name") { value("г. Минск") }
            jsonPath("$.coverage.children[6].children[0].percent") { value(10.0) }
            jsonPath("$.counts.ALL") { value(8) }
        }
        report("province").andExpect {
            jsonPath("$.coverage.children.length()") { value(21) }
            jsonPath("$.coverage.children[12].name") { value(district) }
            jsonPath("$.coverage.children[12].percent") { value(100.0) }
            jsonPath("$.counts.ALL") { value(6) }
        }
        report("head").andExpect {
            jsonPath("$.coverage.children.length()") { value(6) }
            jsonPath("$.coverage.children[5].percent") { value(100.0) }
            jsonPath("$.coverage.percent") { value(100.0) }
            jsonPath("$.counts.ALL") { value(5) }
        }
        report("unassigned").andExpect { jsonPath("$.coverage.percent") { doesNotExist() } }
        report("manager").andExpect { status { isForbidden() } }
        mvc.get("/web/overview") { header("X-Journal-Request","1") }.andExpect { status { isUnauthorized() } }
    }

    @Test
    fun councilDirectoryAndScope() {
        val districts = Territories.regions.filterKeys { it != "г. Минск" }.values.flatten()
        assertEquals(districts.toSet(), Territories.councilsByDistrict.keys)
        assertEquals(1117, Territories.councilsByDistrict.values.sumOf { it.size })
        for ((_, names) in Territories.councilsByDistrict) {
            check(names.isNotEmpty() && names.distinct().size == names.size && names.all { it.endsWith(" сельсовет") })
        }
        check(Territories.councils("г. Минск", "Октябрьский район").isEmpty())
        check(Territories.councils("Гомельская область", "Октябрьский район").isNotEmpty())
        assertEquals(21, Territories.councils("Брестская область", "Пинский район").size)
        assertEquals(5, Territories.councils("Могилевская область", "Круглянский").size)
        val admin = login("manager")
        mvc.get("/web/accounts/territories") { session = admin; header("X-Journal-Request","1") }
            .andExpect { jsonPath("$.councils['Круглянский район'].length()") { value(5) } }
        fun assign(who: MockHttpSession, name: String, target: Long = officer.id) =
            mvc.put("/web/accounts/$target/council") {
                session = who; header("X-Journal-Request","1"); contentType = APPLICATION_JSON
                content = """{"council":"$name"}"""
            }
        val council = "Круглянский сельсовет"
        assign(login("first"),council).andExpect { status { isForbidden() } }
        assign(login("head"),council).andExpect { status { isForbidden() } }
        assign(admin,council,users.findByLogin("head")!!.id).andExpect { status { isBadRequest() } }
        assign(admin,"Миорский сельсовет").andExpect { status { isBadRequest() } }
        assign(admin,council).andExpect { status { isNoContent() } }
        assertEquals(council, users.findByLogin("first")!!.accessCouncil)
        report("head").andExpect {
            jsonPath("$.coverage.children.length()") { value(5) }
            jsonPath("$.coverage.children[2].name") { value(council) }
            jsonPath("$.coverage.children[2].percent") { value(100.0) }
            jsonPath("$.coverage.children[0].percent") { doesNotExist() }
        }
        report("national").andExpect {
            jsonPath("$.coverage.children[5].children[12].children[2].assigned") { value(2) }
            jsonPath("$.coverage.children[6].children[3].children.length()") { value(0) }
        }
        report("first").andExpect { jsonPath("$.coverage.children.length()") { value(0) } }
        assign(admin,"").andExpect { status { isNoContent() } }
        assertEquals(null, users.findByLogin("first")!!.accessCouncil)
    }

    @Test
    fun countersMatchSearchAndVacantIsNotAbandoned() {
        val current = login("first")
        val expected = mapOf("RESIDENTIAL" to 1, "NOT_ABANDONED" to 2, "ABANDONED" to 1,
            "REGISTERED" to 1, "OWNERS" to 1, "RESIDENTS" to 2)
        val overview = report("first")
        for ((key,count) in expected) {
            overview.andExpect { jsonPath("$.counts.$key") { value(count) } }
            search(current,"""{"category":"$key"}""").andExpect {
                status { isOk() }; jsonPath("$.total") { value(count) }
            }
        }
        search(current,"""{"category":"NOT_ABANDONED","status":"VACANT","query":"садовая 12 кв. 4"}""")
            .andExpect { jsonPath("$.total") { value(1) } }
        search(current,"""{"category":"OWNERS","query":"ПЕТРОВ"}""")
            .andExpect { jsonPath("$.total") { value(1) } }
        search(current,"""{"category":"RESIDENTIAL","query":"Павлов"}""")
            .andExpect { jsonPath("$.total") { value(0) } }
    }

    @Test
    fun aPreviousStatusCannotReappearInFilteredResults() {
        val current = login("first")
        logs.saveAndFlush(SectorLog(ownerId = officer.id,house = "12",street="Садовая",premisesStatus=PremisesStatus.ABANDONED))
        report("first").andExpect {
            jsonPath("$.counts.REGISTERED") { value(0) }
            jsonPath("$.counts.RESIDENTIAL") { value(0) }
            jsonPath("$.counts.ABANDONED") { value(2) }
        }
        search(current,"""{"category":"REGISTERED","query":"Иванова"}""")
            .andExpect { jsonPath("$.total") { value(0) } }
    }
}

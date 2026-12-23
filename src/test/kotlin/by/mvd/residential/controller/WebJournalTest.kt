package by.mvd.residential.controller

import by.mvd.residential.model.entity.PremisesStatus
import by.mvd.residential.config.JournalVisitDateBackfill
import org.springframework.jdbc.core.JdbcTemplate
import by.mvd.residential.model.entity.SectorLog
import by.mvd.residential.model.entity.User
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
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import kotlin.test.assertTrue

@SpringBootTest
@ActiveProfiles("dev")
@AutoConfigureMockMvc
@Transactional
class WebJournalTest {
    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var users: UserRepository
    @Autowired lateinit var logs: SectorLogRepository
    @Autowired lateinit var passwords: PasswordHasher
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var backfill: JournalVisitDateBackfill
    lateinit var alice: User
    lateinit var bob: User

    @BeforeEach
    fun accounts() {
        val hash = passwords.encode("test-only")
        alice = users.save(User(login = "web-a", fullName = "Сотрудник А", passwordHash = hash))
        bob = users.save(User(login = "web-b", fullName = "Сотрудник Б", passwordHash = hash))
    }

    private fun login(user: User): MockHttpSession {
        val result = mvc.post("/web/session") {
            header("X-Journal-Request", "1")
            contentType = APPLICATION_JSON
            content = """{"login":"${user.login}","password":"test-only"}"""
        }.andExpect {
            status { isOk() }
            jsonPath("$.fullName") { value(user.fullName) }
            jsonPath("$.token") { doesNotExist() }
            header { string("Cache-Control", "no-store") }
        }.andReturn()
        return result.request.getSession(false) as MockHttpSession
    }

    private fun search(session: MockHttpSession, body: String) = mvc.post("/web/records/search") {
        this.session = session
        header("X-Journal-Request", "1")
        contentType = APPLICATION_JSON
        content = body
    }

    @Test
    fun `одна версия для страницы ресурсов и анонимной проверки без сеанса`() {
        val result = mvc.get("/journal/version.txt").andExpect {
            status { isOk() }
            header { string("Cache-Control", "no-store") }
            header { doesNotExist("Set-Cookie") }
        }.andReturn()
        assertTrue(result.request.getSession(false) == null)
        val version = result.response.contentAsString.trim()
        assertTrue(version.matches(Regex("[0-9a-f]{64}")))
        val html = mvc.get("/index.html").andExpect {
            status { isOk() }
            header { string("Cache-Control", "no-store") }
        }.andReturn().response.contentAsString
        assertTrue(!html.contains("@JOURNAL_VERSION@"))
        for (path in listOf("theme.js", "journal.css", "journal.js", "security.js", "update.js", "district.svg", "mark.svg", "councils.tsv")) {
            assertTrue(html.contains("/journal/$path?v=$version"))
        }
        val script = mvc.get("/journal/update.js?v=$version").andExpect {
            status { isOk() }
            header { string("Cache-Control", "no-store") }
        }.andReturn().response.contentAsString
        assertTrue(script.contains(version))
    }

    @Test
    fun `список поиск и карточка ограничены владельцем`() {
        val a = logs.save(SectorLog(ownerId = alice.id, city = "Тестоград", fullName = "Житель А"))
        val b = logs.save(SectorLog(ownerId = bob.id, city = "Тестоград", fullName = "Житель Б"))
        val first = login(alice)
        val second = login(bob)
        search(first, """{"query":"тестог","status":"RESIDENTIAL"}""").andExpect {
            status { isOk() }; jsonPath("$.total") { value(1) }; jsonPath("$.records[0].id") { value(a.id.toString()) }
        }
        search(second, "{}").andExpect {
            status { isOk() }; jsonPath("$.total") { value(1) }; jsonPath("$.records[0].fullName") { value("Житель Б") }
        }
        mvc.get("/web/records/${a.id}") { session = first; header("X-Journal-Request","1") }
            .andExpect { status { isOk() }; jsonPath("$.record.fullName") { value("Житель А") } }
        mvc.get("/web/records/${b.id}") { session = first; header("X-Journal-Request","1") }
            .andExpect { status { isNotFound() } }
        mvc.get("/api/me/sector-logs") { session = first }.andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `закрытый сеанс и ошибочный пароль не дают доступа`() {
        mvc.post("/web/session") { contentType = APPLICATION_JSON; content = "{}" }
            .andExpect { status { isForbidden() } }
        mvc.post("/web/session") {
            header("X-Journal-Request","1"); contentType = APPLICATION_JSON
            content = """{"login":"web-a","password":"wrong"}"""
        }.andExpect { status { isUnauthorized() } }
        val active = login(alice)
        mvc.delete("/web/session") { session = active; header("X-Journal-Request","1") }
            .andExpect { status { isNoContent() } }
        assertTrue(active.isInvalid)
        mvc.post("/web/records/search") { header("X-Journal-Request","1"); contentType = APPLICATION_JSON; content = "{}" }
            .andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `поиск разбирает обозначения дома и квартиры и сравнивает номера целиком`() {
        fun add(number: String, flat: String, who: User = alice) = logs.save(
            SectorLog(ownerId = who.id, city = "Тестоград", street = "ул. Садовая",
                house = number, apartment = flat, fullName = "Петров Пётр")
        )
        val expected = add("д. 12", "кв. 4")
        add("12А", "4"); add("120", "4"); add("12", "40"); add("12/1", "4"); add("12", "4", bob)
        val active = login(alice)
        for (term in listOf("Садовая 12 кв. 4", "ул. Садовая, д. 12, кв. 4", "Тестоград, САДОВАЯ дом 12 квартира 4")) {
            search(active, """{"query":"$term"}""").andExpect {
                status { isOk() }
                jsonPath("$.total") { value(1) }
                jsonPath("$.records[0].id") { value(expected.id.toString()) }
            }
        }
        search(active, """{"query":"12"}""").andExpect { jsonPath("$.total") { value(2) } }
        search(active, """{"query":"Садовая 12а"}""").andExpect { jsonPath("$.total") { value(1) } }
        search(active, """{"query":"12/1"}""").andExpect { jsonPath("$.total") { value(1) } }
        search(active, """{"query":"Петров Пё"}""").andExpect { jsonPath("$.total") { value(5) } }
    }

    @Test
    fun `период включителен а порядок обходов не зависит от момента отправки`() {
        fun visit(date: String) = logs.save(SectorLog(ownerId = alice.id, date = date))
        val newest = visit("01.01.2026")
        val middle = visit("31.12.2025")
        val oldest = visit("2025-02-28")
        val invalid = visit("31.02.2025")
        val active = login(alice)
        search(active, "{}").andExpect {
            jsonPath("$.records[0].id") { value(newest.id.toString()) }
            jsonPath("$.records[3].id") { value(invalid.id.toString()) }
        }
        search(active, """{"order":"OLDEST"}""").andExpect {
            jsonPath("$.records[0].id") { value(oldest.id.toString()) }
            jsonPath("$.records[3].id") { value(invalid.id.toString()) }
        }
        search(active, """{"from":"2025-12-31","through":"2026-01-01","order":"OLDEST"}""").andExpect {
            jsonPath("$.total") { value(2) }
            jsonPath("$.records[0].id") { value(middle.id.toString()) }
        }
        search(active, """{"from":"2026-01-01","through":"2026-01-01"}""").andExpect { jsonPath("$.total") { value(1) } }
        search(active, """{"from":"2026-01-02","through":"2026-01-01"}""").andExpect { status { isBadRequest() } }
    }

    @Test
    fun `обновление сохраняет исходные даты старых карточек и переносит допустимые даты`() {
        val valid = logs.saveAndFlush(SectorLog(ownerId = alice.id, date = " 9.2.2024 "))
        val leap = logs.saveAndFlush(SectorLog(ownerId = alice.id, date = "29.02.2024"))
        logs.saveAndFlush(SectorLog(ownerId = alice.id, date = "29.02.2025"))
        jdbc.update("update sector_logs set visit_date = null where owner_id = ?", alice.id)
        repeat(2) { backfill.run() }
        search(login(alice), """{"from":"2024-02-09","through":"2024-02-29"}""").andExpect {
            jsonPath("$.total") { value(2) }
            jsonPath("$.records[0].id") { value(leap.id.toString()) }
            jsonPath("$.records[1].id") { value(valid.id.toString()) }
            jsonPath("$.records[1].date") { value(" 9.2.2024 ") }
        }
    }

    @Test
    fun `фильтр учитывает старые записи и разбивает большой журнал на страницы`() {
        repeat(26) { logs.save(SectorLog(ownerId = alice.id, street = "Садовая", house = it.toString())) }
        logs.save(SectorLog(ownerId = alice.id, premisesStatus = PremisesStatus.VACANT, fullName = "Пустующий дом"))
        val active = login(alice)
        search(active, """{"query":"садовая","status":"RESIDENTIAL","page":1}""").andExpect {
            status { isOk() }; jsonPath("$.total") { value(26) }; jsonPath("$.pages") { value(2) }
            jsonPath("$.records.length()") { value(1) }
        }
        search(active, """{"status":"VACANT"}""").andExpect { jsonPath("$.total") { value(1) } }
        search(active, """{"query":"нет совпадений"}""").andExpect { jsonPath("$.total") { value(0) } }
        search(active, """{"page":-1}""").andExpect { status { isBadRequest() } }
    }
}

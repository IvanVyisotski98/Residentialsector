package by.mvd.residential.controller

import by.mvd.residential.model.entity.PremisesStatus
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

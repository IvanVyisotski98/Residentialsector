package by.mvd.residential.controller

import by.mvd.residential.model.entity.*
import by.mvd.residential.repository.*
import by.mvd.residential.security.*
import dev.samstevens.totp.code.DefaultCodeGenerator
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
import tools.jackson.databind.ObjectMapper
import java.time.Instant
import kotlin.test.*

@SpringBootTest
@ActiveProfiles("dev")
@AutoConfigureMockMvc
@Transactional
class AccountProtectionTest {
    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var users: UserRepository
    @Autowired lateinit var passwords: PasswordHasher
    @Autowired lateinit var factors: FactorRepository
    @Autowired lateinit var notices: NoticeRepository
    @Autowired lateinit var sessions: CurrentUserResolver
    @Autowired lateinit var mapper: ObjectMapper
    @Autowired lateinit var throttle: LoginThrottle
    @Autowired lateinit var auth: EmployeeCredentials
    private lateinit var leader: User
    private lateinit var officer: User
    private lateinit var admin: User

    @BeforeEach
    fun setup() {
        val hash = passwords.encode("example-only")
        fun employee(name: String, role: AccessRole) =
            users.save(User(login = name, fullName = name, accessRole = role, passwordHash = hash))
        leader = employee("fixture-head",AccessRole.MINISTRY)
        admin = employee("fixture-admin",AccessRole.ADMIN)
        officer = employee("fixture-staff",AccessRole.OFFICER)
    }

    private fun signIn(person: User, code: String = "", mobile: Boolean = false) =
        mvc.post(if (mobile) "/api/auth/login" else "/web/session") {
            header("X-Journal-Request", "1")
            contentType = APPLICATION_JSON
            content = """{"login":"${person.login}","password":"example-only","code":"$code"}"""
        }

    private fun browser(person: User) =
        (signIn(person).andExpect { status { isOk() } }.andReturn().request.getSession(false) as MockHttpSession)
            .apply { maxInactiveInterval = 1200 } // MockMvc не читает тайм-аут контейнера Tomcat.

    private fun postAs(who: MockHttpSession, path: String, body: String) = mvc.post("/web/security/$path") {
        session = who
        header("X-Journal-Request", "1")
        contentType = APPLICATION_JSON
        content = body
    }

    @Test
    fun enrollAndRecoverAcrossClients() {
        val first = browser(leader)
        val old = browser(leader)
        val oldPhone = sessions.issue(leader)
        val setup = postAs(first, "setup", """{"password":"example-only"}""").andExpect {
            status { isOk() }
            header { string("Cache-Control", "no-store") }
            jsonPath("$.qr") { isNotEmpty() }
        }.andReturn().response.contentAsString
        assertFalse(factors.existsById(leader.id))
        val secret = mapper.readTree(setup).get("secret").asString()
        val now = Instant.now().epochSecond/30
        val generator = DefaultCodeGenerator()
        val code = generator.generate(secret, now)
        val body = postAs(first, "confirm", """{"code":"$code"}""").andExpect {
            status { isOk() }
        }.andReturn().response.contentAsString
        val backup = mapper.readTree(body).get(0).asString()
        val saved = factors.findById(leader.id).get()
        assertFalse(saved.sealedKey.contains(secret))
        assertFalse(saved.recoveryHashes.contains(backup))
        assertNull(sessions.resolve("Bearer $oldPhone"))
        mvc.get("/web/session") { session = old; header("X-Journal-Request","1") }.andExpect { status { isUnauthorized() } }
        mvc.get("/web/security") { session = first; header("X-Journal-Request","1") }.andExpect {
            status { isOk() }; jsonPath("$.enabled") { value(true) }; jsonPath("$.remaining") { value(8) }
        }
        signIn(leader).andExpect { status { isEqualTo(428) } }
        signIn(leader, mobile = true).andExpect { status { isEqualTo(428) } }
        signIn(leader, code).andExpect { status { isUnauthorized() } }
        signIn(leader, generator.generate(secret,now + 1),true).andExpect { status { isOk() } }
        signIn(leader, backup).andExpect { status { isOk() } }
        signIn(leader, backup).andExpect { status { isUnauthorized() } }
        assertEquals(7, factors.findById(leader.id).get().recoveryHashes.split(",").size)
    }

    @Test
    fun adminManagesDevicesAndNotices() {
        val boss = browser(admin)
        val other = browser(leader)
        val personal = browser(officer)
        val token = sessions.issue(officer, "Test phone")
        val response = postAs(boss,"devices","""{"login":"fixture-staff"}""").andExpect {
            status { isOk() }
        }.andReturn().response.contentAsString
        assertFalse(response.contains(token))
        assertFalse(response.contains("tokenHash"))
        val rows = mapper.readTree(response)
        assertEquals(2, rows.size())
        postAs(other,"devices","""{"login":"fixture-staff"}""").andExpect {
            jsonPath("$[0].login") { value("fixture-head") }
        }
        for (row in rows) {
            val path = "/web/security/devices/" + row.get("ref").asString()
            mvc.delete(path) { session = other; header("X-Journal-Request","1") }.andExpect { status { isNotFound() } }
            mvc.delete(path) { session = boss; header("X-Journal-Request","1") }.andExpect { status { isNoContent() } }
        }
        assertNull(sessions.resolve("Bearer $token"))
        assertTrue(personal.isInvalid)
        assertFalse(boss.isInvalid)
        postAs(browser(officer), "setup","""{"password":"example-only"}""").andExpect { status { isForbidden() } }
        notices.save(SecurityNotice(subject = "fixture-staff", reason = "Test notice"))
        mvc.get("/web/security/notices") { session = other; header("X-Journal-Request","1") }
            .andExpect { status { isForbidden() } }
        val events = mvc.get("/web/security/notices") { session = boss; header("X-Journal-Request","1") }
            .andExpect { status { isOk() } }.andReturn().response.contentAsString
        val id = mapper.readTree(events).get(0).get("id").asLong()
        mvc.put("/web/security/notices/$id") { session = boss; header("X-Journal-Request","1") }
            .andExpect { status { isNoContent() } }
        assertEquals(admin.login, notices.findById(id).get().reviewedBy)
    }

    @Test
    fun alertAtLimitUsesDirectoryIdentity() {
        val login = "fixture-limit"
        users.save(User(login = login, fullName = "Sample", blocked = true, passwordHash = passwords.encode("fixture")))
        repeat(7) { throttle.check<String>(login) { null } }
        assertNull(auth.authenticate(by.mvd.residential.dto.LoginRequest(login,"fixture")))
        assertTrue(notices.findAll().any { it.subject == login && "лимит" in it.reason })
    }
}

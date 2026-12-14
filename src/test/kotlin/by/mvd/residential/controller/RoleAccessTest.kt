package by.mvd.residential.controller

import by.mvd.residential.model.entity.*
import by.mvd.residential.config.StaffBootstrap
import by.mvd.residential.config.StaffEntry
import java.util.Base64
import kotlin.test.assertFailsWith
import by.mvd.residential.repository.SectorLogRepository
import by.mvd.residential.repository.UserRepository
import by.mvd.residential.security.CurrentUserResolver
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
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import tools.jackson.databind.ObjectMapper

@SpringBootTest
@ActiveProfiles("dev")
@AutoConfigureMockMvc
@Transactional
class RoleAccessTest {
    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var users: UserRepository
    @Autowired lateinit var logs: SectorLogRepository
    @Autowired lateinit var passwords: PasswordHasher
    @Autowired lateinit var sessions: CurrentUserResolver
    @Autowired lateinit var mapper: ObjectMapper
    private lateinit var roles: Map<AccessRole, User>
    private lateinit var entries: List<SectorLog>

    @BeforeEach
    fun setup() {
        val hash = passwords.encode("role-test")
        fun user(name: String, role: AccessRole, region: String? = "A", district: String? = "1") =
            users.save(User(login = name, passwordHash = hash, fullName = name, accessRole = role,
                accessRegion = region, accessDistrict = district, department = "Не влияет на доступ"))
        roles = AccessRole.entries.associateWith { user("role-${it.name}", it) }
        val authors = listOf(roles.getValue(AccessRole.OFFICER), user("neighbour", AccessRole.OFFICER),
            user("other-district", AccessRole.OFFICER, "A", "2"), user("other-area", AccessRole.OFFICER, "B", "1"),
            user("legacy-officer", AccessRole.OFFICER, null, null))
        entries = authors.map { author ->
            logs.save(SectorLog(ownerId = author.id, fullName = "Sample " + author.login, region = "A", street = "Общая"))
        }
        logs.saveAndFlush(SectorLog(userId = authors.first().id, fullName = "Sample unowned"))
    }

    private fun login(role: AccessRole): MockHttpSession {
        val result = mvc.post("/web/session") {
            header("X-Journal-Request", "1")
            contentType = APPLICATION_JSON
            content = """{"login":"role-${role.name}","password":"role-test"}"""
        }.andExpect { status { isOk() }; jsonPath("$.role") { value(role.name) } }.andReturn()
        return result.request.getSession(false) as MockHttpSession
    }

    private fun token(role: AccessRole) = "Bearer " + sessions.issue(roles.getValue(role))

    @Test
    fun staffBootstrapIsIdempotentAndDoesNotPromoteLegacyAccounts() {
        val hash = passwords.encode("new-account-password")
        val existing = users.findByLogin("legacy-officer")!!
        val assignment = Assignment("legacy-officer","Сотрудник",AccessRole.OFFICER,"Отдел","А","Район")
        fun runImport(vararg entries: StaffEntry) {
            val input = Base64.getEncoder().encodeToString(mapper.writeValueAsBytes(entries))
            StaffBootstrap(users,mapper,input).run()
        }
        repeat(2) {
            runImport(StaffEntry(assignment, existing = true), StaffEntry(
                Assignment("new-admin","Администратор",AccessRole.ADMIN,"Отдел"), hash))
        }
        val updated = users.findByLogin("legacy-officer")!!
        assertEquals(existing.passwordHash, updated.passwordHash)
        assertEquals("Район",updated.accessDistrict)
        assertEquals(AccessRole.ADMIN,users.findByLogin("new-admin")!!.accessRole)
        assertFailsWith<IllegalArgumentException> {
            runImport(StaffEntry(assignment.copy(role = AccessRole.MINISTRY), existing = true))
        }
    }

    @Test
    fun webScopeAppliesToListCountsAndDetail() {
        val counts = mapOf(AccessRole.OFFICER to 1, AccessRole.DISTRICT_HEAD to 2,
            AccessRole.REGION to 3, AccessRole.MINISTRY to 5)
        for ((role, count) in counts) {
            val current = login(role)
            mvc.post("/web/records/search") {
                session = current; header("X-Journal-Request", "1"); contentType = APPLICATION_JSON
                content = """{"query":"Sample","role":"MINISTRY","accessRegion":"B"}"""
            }.andExpect { status { isOk() }; jsonPath("$.total") { value(count) } }
            entries.forEachIndexed { index, record ->
                mvc.get("/web/records/${record.id}") { session = current; header("X-Journal-Request", "1") }
                    .andExpect { status { if (index < count) isOk() else isNotFound() } }
            }
            mvc.get("/web/accounts") { session = current; header("X-Journal-Request", "1") }
                .andExpect { status { isForbidden() } }
        }
    }

    @Test
    fun mobileReadOnlyAndNoSyncForSupervisorsOrAdmin() {
        mvc.get("/api/me/review/overview").andExpect { status { isUnauthorized() } }
        for (role in AccessRole.entries) {
            val auth = token(role)
            mvc.get("/api/me/review/overview") { header("Authorization", auth) }.andExpect {
                status { if (role.supervisor) isOk() else isForbidden() }
                if (role.supervisor) {
                    header { string("Cache-Control", "no-store") }
                    jsonPath("$.employee.role") { value(role.name) }
                    jsonPath("$.employee.position") { value(role.label) }
                    jsonPath("$.overview.counts.ALL") { value(when(role) {
                        AccessRole.MINISTRY -> 5
                        AccessRole.REGION -> 3
                        else -> 2
                    }) }
                }
            }
            mvc.post("/api/me/review/search") {
                header("Authorization", auth); contentType = APPLICATION_JSON; content = "{}"
            }.andExpect {
                status { if (role.supervisor) isOk() else isForbidden() }
                if (role.supervisor) jsonPath("$.total") { value(when(role) {
                    AccessRole.MINISTRY -> 5
                    AccessRole.REGION -> 3
                    else -> 2
                }) }
            }
            if (role == AccessRole.OFFICER) continue
            for (prefix in listOf("/api", "/api/me")) {
                mvc.get("$prefix/sector-logs") { header("Authorization", auth) }.andExpect { status { isForbidden() } }
                mvc.get("$prefix/sector-logs/search?name=Sample") { header("Authorization", auth) }.andExpect { status { isForbidden() } }
                mvc.post("$prefix/sector-logs") {
                    header("Authorization", auth); contentType = APPLICATION_JSON; content = "{}"
                }.andExpect { status { isForbidden() } }
                mvc.delete("$prefix/sector-logs/${entries.first().id}") {
                    header("Authorization", auth)
                }.andExpect { status { isForbidden() } }
            }
        }
        mvc.get("/api/me/review/${entries[3].id}") {
            header("Authorization", token(AccessRole.REGION))
        }.andExpect { status { isNotFound() } }
        mvc.get("/api/me/review/${entries[1].id}") {
            header("Authorization", token(AccessRole.DISTRICT_HEAD))
        }.andExpect { status { isOk() } }
    }

    @Test
    fun adminCannotReadCardsAndBlockingEndsBothSessions() {
        val admin = login(AccessRole.ADMIN)
        val sessionBefore = login(AccessRole.OFFICER)
        val old = token(AccessRole.OFFICER)
        mvc.get("/web/records/${entries.first().id}") { session = admin; header("X-Journal-Request", "1") }
            .andExpect { status { isForbidden() } }
        mvc.post("/web/records/search") {
            session = admin; header("X-Journal-Request","1"); contentType = APPLICATION_JSON; content = "{}"
        }.andExpect { status { isForbidden() } }
        mvc.get("/web/accounts") { session = admin; header("X-Journal-Request","1") }
            .andExpect { status { isOk() }; jsonPath("$.accounts[0].passwordHash") { doesNotExist() } }
        fun block(role: AccessRole, value: Boolean) = mvc.put("/web/accounts/${roles.getValue(role).id}/block") {
            session = admin; header("X-Journal-Request", "1"); contentType = APPLICATION_JSON
            content = """{"blocked":$value}"""
        }
        block(AccessRole.ADMIN,true).andExpect { status { isForbidden() } }
        block(AccessRole.OFFICER,true).andExpect { status { isNoContent() } }
        mvc.post("/api/auth/login") {
            contentType = APPLICATION_JSON; content = """{"login":"role-OFFICER","password":"role-test"}"""
        }.andExpect { status { isUnauthorized() } }
        block(AccessRole.OFFICER,false).andExpect { status { isNoContent() } }
        mvc.get("/web/session") { session = sessionBefore; header("X-Journal-Request","1") }
            .andExpect { status { isUnauthorized() } }
        mvc.get("/api/me/dashboard") { header("Authorization",old) }.andExpect { status { isUnauthorized() } }
        login(AccessRole.OFFICER)
    }

    @Test
    fun onlyAdminCreatesNamedAccountsAndProfileCannotChangeAccess() {
        val admin = login(AccessRole.ADMIN)
        val staff = login(AccessRole.OFFICER)
        fun create(who: MockHttpSession, role: String) = mvc.post("/web/accounts") {
            session = who; header("X-Journal-Request", "1"); contentType = APPLICATION_JSON
            content = """{"assignment":{"login":"new-person","fullName":"Сотрудник","role":"$role","unit":"Отдел","region":"A"},
                "password":"test-password-12345"}"""
        }
        create(staff, "REGION").andExpect { status { isForbidden() } }
        create(admin, "ADMIN").andExpect { status { isForbidden() } }
        create(admin, "DISTRICT_HEAD").andExpect { status { isBadRequest() } }
        create(admin, "REGION").andExpect { status { isCreated() }; jsonPath("$.password") { doesNotExist() } }
        create(admin, "REGION").andExpect { status { isConflict() } }
        val user = users.findByLogin("new-person")!!
        assertTrue(passwords.matches("test-password-12345", user.passwordHash))
        assertFalse(user.blocked)
        val officer = roles.getValue(AccessRole.OFFICER)
        mvc.put("/api/profile") {
            header("Authorization",token(AccessRole.OFFICER)); contentType = APPLICATION_JSON
            content = """{"department":"Отдел","accessRole":"ADMIN","accessRegion":"B","accessDistrict":"2"}"""
        }.andExpect { status { isOk() } }
        val after = users.findById(officer.id).orElseThrow()
        assertEquals(AccessRole.OFFICER,after.accessRole)
        assertEquals("A",after.accessRegion)
        assertEquals("1",after.accessDistrict)
    }
}

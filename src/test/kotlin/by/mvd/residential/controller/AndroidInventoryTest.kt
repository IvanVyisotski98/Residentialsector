package by.mvd.residential.controller

import by.mvd.residential.model.entity.AccessRole
import by.mvd.residential.model.entity.User
import by.mvd.residential.repository.UserRepository
import by.mvd.residential.security.CurrentUserResolver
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
import java.security.MessageDigest
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.HexFormat
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@SpringBootTest
@ActiveProfiles("dev")
@AutoConfigureMockMvc
@Transactional
class AndroidInventoryTest {
    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var users: UserRepository
    @Autowired lateinit var installs: InstallationRepository
    @Autowired lateinit var sessions: CurrentUserResolver
    @Autowired lateinit var packages: AndroidPackages
    private lateinit var officer: User
    private lateinit var chief: User
    private lateinit var admin: User
    private val first = UUID.randomUUID()
    private val second = UUID.randomUUID()

    private fun user(login: String, role: AccessRole = AccessRole.OFFICER, blocked: Boolean = false) =
        users.save(User(login = login, passwordHash = "fixture", fullName = login, accessRole = role, blocked = blocked))

    @BeforeEach
    fun setup() {
        admin = user("inventory-admin", AccessRole.ADMIN)
        officer = user("inventory-officer")
        chief = user("inventory-chief", AccessRole.MINISTRY)
        user("inventory-blocked", blocked = true)
        publish(5, "1.4")
    }

    private fun publish(code: Int, name: String) {
        val file = "test-release".toByteArray()
        packages.publish(AndroidVersion(code, name, file.size.toLong(),
            HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(file))), file.inputStream())
    }

    private fun list(filter: String = "{}", viewer: User = admin) = mvc.post("/web/accounts/search") {
        session = MockHttpSession().apply {
            setAttribute(WEB_OWNER, viewer.id)
            setAttribute(WEB_VERSION, viewer.accessVersion)
        }
        header("X-Journal-Request", "1")
        contentType = APPLICATION_JSON
        content = filter
    }

    private fun report(owner: User?, device: UUID, code: Int, name: String) = mvc.post("/api/android/installation") {
        if (owner != null) header("Authorization", "Bearer " + sessions.issue(owner))
        contentType = APPLICATION_JSON
        content = """{"installation":"$device","name":"$name","code":$code,"model":"Sample Phone"}"""
    }

    @Test
    fun multiPhoneUpdatesAndNewRelease() {
        report(officer, first, 5, "1.4").andExpect { status { isNoContent() } }
        report(officer, second, 4, "1.3").andExpect { status { isNoContent() } }
        val answer = list("""{"mobile":"OUTDATED"}""").andExpect {
            status { isOk() }
            jsonPath("$.total") { value(1) }
            jsonPath("$.mobile.active") { value(2) }
            jsonPath("$.mobile.outdated") { value(1) }
            jsonPath("$.mobile.unknown") { value(1) }
            jsonPath("$.accounts[0].login") { value(officer.login) }
            jsonPath("$.accounts[0].mobile.phones.length()") { value(2) }
        }.andReturn().response.contentAsString
        assertFalse(answer.contains(first.toString()))
        report(officer, second, 5, "1.4").andExpect { status { isNoContent() } }
        assertEquals(2L, installs.count())
        list("""{"mobile":"CURRENT"}""").andExpect {
            jsonPath("$.total") { value(1) }
            jsonPath("$.mobile.current") { value(1) }
            jsonPath("$.accounts[0].mobile.status") { value("CURRENT") }
        }
        publish(6, "1.5")
        list("""{"mobile":"OUTDATED"}""").andExpect {
            jsonPath("$.mobile.release") { value("1.5") }
            jsonPath("$.total") { value(1) }
        }
    }

    @Test
    fun ownerAndAdminScopeAndMissingVersions() {
        report(null, first, 5, "1.4").andExpect { status { isUnauthorized() } }
        report(admin, first, 5, "1.4").andExpect { status { isForbidden() } }
        report(chief, first, 6, "1.5").andExpect { status { isBadRequest() } }
        report(chief, first, 5, "1.3").andExpect { status { isBadRequest() } }
        report(chief, first, 5, "1.4").andExpect { status { isNoContent() } }
        report(officer, first, 4, "1.3").andExpect { status { isNoContent() } }
        list(viewer = chief).andExpect { status { isForbidden() } }
        list(viewer = officer).andExpect { status { isForbidden() } }
        installs.findByOwnerIdInOrderByReportedAtDesc(listOf(officer.id)).single().reportedAt =
            Instant.now().minus(31, ChronoUnit.DAYS)
        installs.flush()
        list("""{"mobile":"UNKNOWN"}""").andExpect {
            jsonPath("$.total") { value(1) }
            jsonPath("$.accounts[0].login") { value(officer.login) }
            jsonPath("$.accounts[0].mobile.phones[0].name") { value("1.3") }
            jsonPath("$.mobile.current") { value(1) }
            jsonPath("$.mobile.outdated") { value(0) }
        }
    }

    @Test
    fun filterIsAppliedBeforePagination() {
        repeat(27) { user("inventory-extra-$it") }
        report(officer, first, 4, "1.3").andExpect { status { isNoContent() } }
        list("""{"mobile":"UNKNOWN","page":1}""").andExpect {
            jsonPath("$.total") { value(28) }
            jsonPath("$.accounts.length()") { value(3) }
        }
        list("""{"mobile":"OUTDATED","role":"OFFICER","query":"inventory"}""").andExpect {
            jsonPath("$.total") { value(1) }
            jsonPath("$.accounts[0].login") { value(officer.login) }
        }
    }
}

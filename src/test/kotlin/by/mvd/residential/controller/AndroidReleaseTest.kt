package by.mvd.residential.controller

import by.mvd.residential.model.entity.User
import by.mvd.residential.repository.UserRepository
import by.mvd.residential.security.CurrentUserResolver
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpSession
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.*
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import java.security.MessageDigest
import java.util.HexFormat
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

@SpringBootTest
@ActiveProfiles("dev")
@AutoConfigureMockMvc
@Transactional
class AndroidReleaseTest {
    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var packages: AndroidPackages
    @Autowired lateinit var users: UserRepository
    @Autowired lateinit var sessions: CurrentUserResolver

    private val file = ByteArray(1_100_005) { (it % 239).toByte() }
    private val version = AndroidVersion(4, "1.3", file.size.toLong(),
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(file)))

    @Test
    fun metadataAndAuthenticatedDownloadsAgree() {
        mvc.get("/mobile/version").andExpect { status { isNoContent() } }
        packages.publish(version, file.inputStream())
        mvc.get("/mobile/version").andExpect {
            status { isOk() }
            header { string("Cache-Control", "no-store") }
            header { doesNotExist("Set-Cookie") }
            jsonPath("$.code") { value(4) }
            jsonPath("$.sha256") { value(version.sha256) }
        }
        val employee = users.save(User(login = "release-test", fullName = "Тест", passwordHash = "fixture"))
        val token = sessions.issue(employee)
        mvc.get("/api/android/4").andExpect { status { isUnauthorized() } }
        mvc.get("/web/android/4") { header("X-Journal-Request", "1") }.andExpect { status { isUnauthorized() } }
        mvc.get("/api/android/4") { header("Authorization", "Bearer $token") }.andExpect {
            status { isOk() }
            content { bytes(file) }
            header { string("Content-Disposition", "attachment; filename=\"ResidentialSector-1.3.apk\"") }
        }
        mvc.get("/web/android/4") {
            header("X-Journal-Request", "1")
            session = MockHttpSession().apply {
                setAttribute(WEB_OWNER, employee.id)
                setAttribute(WEB_VERSION, employee.accessVersion)
            }
        }.andExpect { status { isOk() }; content { bytes(file) } }
        packages.publish(version.copy(code = 5, name = "1.4"), file.inputStream())
        mvc.get("/api/android/4") { header("Authorization", "Bearer $token") }.andExpect { status { isNotFound() } }
        assertEquals(5, packages.current()?.code)
    }

    @Test
    fun rejectedUploadAndInterruptedTransferPreserveLatestVersion() {
        packages.publish(version, file.inputStream())
        mvc.put("/mobile/release") {
            contentType = MediaType.APPLICATION_OCTET_STREAM
            header("X-Release-Code", "5")
            header("X-Release-Name", "1.4")
            header("X-Release-SHA256", version.sha256)
            header("X-Release-Signature", "not-signed")
            content = file
        }.andExpect { status { isForbidden() } }
        assertFailsWith<ResponseStatusException> { packages.publish(version, file.inputStream()) }
        assertFailsWith<ResponseStatusException> {
            packages.publish(version.copy(code = 5), file.copyOf(200).inputStream())
        }
        assertFailsWith<ResponseStatusException> {
            packages.publish(version.copy(code = 5), ByteArray(file.size).inputStream())
        }
        assertEquals(version, packages.current())
    }
}

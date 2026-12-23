package by.mvd.residential.controller

import by.mvd.residential.dto.LoginRequest
import by.mvd.residential.dto.LoginResponse
import by.mvd.residential.model.entity.User
import by.mvd.residential.repository.UserRepository
import by.mvd.residential.security.LoginThrottle
import by.mvd.residential.security.PasswordHasher
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType.APPLICATION_JSON
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@SpringBootTest
@ActiveProfiles("dev")
@AutoConfigureMockMvc
@Transactional
class LoginPolicyTest {
    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var users: UserRepository
    @Autowired lateinit var passwords: PasswordHasher
    @Autowired lateinit var throttle: LoginThrottle

    @Test
    fun bothClientsObserveTheSamePauseWithoutStartingASession() {
        // Симулируем состояние счётчика без отправки паролей для его заполнения.
        repeat(8) { throttle.check<String>("pause-fixture") { null } }
        for (path in listOf("/web/session", "/api/auth/login")) {
            val result = mvc.post(path) {
                header("X-Journal-Request", "1")
                contentType = APPLICATION_JSON
                content = """{"login":"pause-fixture","password":"fixture"}"""
            }.andExpect {
                status { isTooManyRequests() }
                header { string("Cache-Control", "no-store") }
                header { doesNotExist("Set-Cookie") }
                content { string("") }
            }.andReturn()
            assertTrue(result.response.getHeader("Retry-After")!!.toInt() in 1..60)
            assertTrue(result.request.getSession(false) == null)
        }
    }

    @Test
    fun tokenAndLogoutResponsesAreNeverCached() {
        users.save(User(login = "sample-mobile", fullName = "Sample", passwordHash = passwords.encode("fixture")))
        mvc.post("/api/auth/login") {
            contentType = APPLICATION_JSON
            content = """{"login":"sample-mobile","password":"fixture"}"""
        }.andExpect {
            status { isOk() }
            header { string("Cache-Control", "no-store") }
            header { string("Cross-Origin-Resource-Policy", "same-origin") }
            jsonPath("$.token") { isNotEmpty() }
        }
        mvc.post("/api/auth/logout").andExpect {
            status { isNoContent() }
            header { string("Cache-Control", "no-store") }
        }
        mvc.get("/api/profile").andExpect {
            status { isUnauthorized() }
            header { string("Cache-Control", "no-store") }
        }
    }

    @Test
    fun browserOriginPolicyForPrivateResponses() {
        for (path in listOf("/web/session", "/api/profile")) {
            mvc.get(path) {
                header("X-Journal-Request", "1")
                header("Sec-Fetch-Site", "cross-site")
            }.andExpect {
                status { isForbidden() }
                header { doesNotExist("Access-Control-Allow-Origin") }
                header { string("Cache-Control", "no-store") }
            }
        }
        mvc.get("/web/session") {
            header("X-Journal-Request", "1")
            header("Sec-Fetch-Site", "same-origin")
        }.andExpect { status { isUnauthorized() } }
        mvc.get("/index.html").andExpect {
            status { isOk() }
            header { string("Permissions-Policy", "camera=(), microphone=(), geolocation=()") }
        }
    }

    @Test
    fun credentialsAreRedactedInDiagnosticStrings() {
        assertFalse(LoginRequest("sample", "private-password").toString().contains("private-password"))
        assertFalse(LoginResponse("private-token", "Sample", 1, "OFFICER", "Sample").toString().contains("private-token"))
    }
}

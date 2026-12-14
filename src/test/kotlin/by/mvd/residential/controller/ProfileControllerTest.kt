package by.mvd.residential.controller

import by.mvd.residential.model.entity.User
import by.mvd.residential.model.entity.SectorLog
import by.mvd.residential.config.LegacyPasswordMigration
import by.mvd.residential.config.FirstAccountInitializer
import by.mvd.residential.security.PasswordHasher
import jakarta.persistence.EntityManager
import by.mvd.residential.model.entity.ApiSession
import by.mvd.residential.repository.ApiSessionRepository
import by.mvd.residential.repository.UserRepository
import by.mvd.residential.repository.SectorLogRepository
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.post
import tools.jackson.databind.ObjectMapper
import org.springframework.test.web.servlet.put
import org.springframework.transaction.annotation.Transactional
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import java.security.MessageDigest
import java.time.Instant
import java.util.HexFormat

@SpringBootTest
@ActiveProfiles("dev")
@AutoConfigureMockMvc
@Transactional
class ProfileControllerTest {

    @Autowired
    lateinit var mockMvc: MockMvc

    @Autowired
    lateinit var userRepository: UserRepository

    @Autowired
    lateinit var logs: SectorLogRepository

    @Autowired
    lateinit var passwords: PasswordHasher

    @Autowired
    lateinit var migration: LegacyPasswordMigration

    @Autowired
    lateinit var entities: EntityManager

    @Autowired
    lateinit var sessions: ApiSessionRepository

    private lateinit var user: User

    @BeforeEach
    fun setUp() {
        user = userRepository.save(
            User(login = "officer", passwordHash = passwords.encode("secret"), fullName = "Петров П.П.")
        )
    }

    @Autowired
    lateinit var mapper: ObjectMapper

    private val token: String get() = login(user)

    private fun login(account: User): String {
        val response = mockMvc.post("/api/auth/login") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"login":"${account.login}","password":"secret"}"""
        }.andExpect {
            status { isOk() }
            jsonPath("$.fullName") { value(account.fullName) }
            jsonPath("$.userId") { value(account.id.toInt()) }
        }.andReturn().response
        return "Bearer " + mapper.readTree(response.contentAsByteArray).get("token").asString()
    }

    @Test
    fun `повторный вход выдаёт новый токен и истёкшая сессия получает 401`() {
        val original = token
        val fresh = token
        assertNotEquals(original, fresh)
        val digest = MessageDigest.getInstance("SHA-256").digest(original.removePrefix("Bearer ").toByteArray())
        val key = HexFormat.of().formatHex(digest)
        val session = sessions.findById(key).orElseThrow()
        sessions.saveAndFlush(ApiSession(key, session.userId, Instant.EPOCH))

        mockMvc.get("/api/profile") {
            header("Authorization", original)
        }.andExpect { status { isUnauthorized() } }
        mockMvc.get("/api/profile") {
            header("Authorization", fresh)
        }.andExpect { status { isOk() } }
    }

    @Test
    fun `первый запуск создаёт учётную запись и сохраняет пароль после перезапуска`() {
        userRepository.deleteAll()
        FirstAccountInitializer(userRepository, passwords, "", "").run()
        assertEquals(0L, userRepository.count())
        FirstAccountInitializer(userRepository, passwords, "first", "test-password").run()
        FirstAccountInitializer(userRepository, passwords, "first", "changed-password").run()
        FirstAccountInitializer(userRepository, passwords, "second", "test-password").run()
        assertEquals(1L, userRepository.count())
        val account = userRepository.findByLogin("first")!!
        assertEquals("", account.legacyPassword)
        assertEquals(true, passwords.matches("test-password", account.passwordHash))
    }

    @Test
    fun `без токена 401`() {
        mockMvc.get("/api/profile").andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `журнал поиск и статистика требуют входа`() {
        for (path in listOf("/api/sector-logs", "/api/sector-logs/search?name=test", "/api/dashboard")) {
            mockMvc.get(path).andExpect { status { isUnauthorized() } }
        }
        mockMvc.post("/api/sector-logs") {
            contentType = MediaType.APPLICATION_JSON
            content = "{}"
        }.andExpect { status { isUnauthorized() } }
        mockMvc.delete("/api/sector-logs/1").andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `два сотрудника одного участка работают только со своими записями`() {
        val colleague = userRepository.save(User(login = "second", districtId = user.districtId,
            passwordHash = passwords.encode("secret"), fullName = "Второй сотрудник"))
        val first = token
        val second = login(colleague)
        val key = java.util.UUID.randomUUID()
        fun create(bearer: String, watch: Boolean): Long {
            val result = mockMvc.post("/api/me/sector-logs") {
                header("Authorization", bearer)
                contentType = MediaType.APPLICATION_JSON
                content = """{"fullName":"Общее имя","house":"1","userId":${user.id},"clientRequestId":"$key","isWatchListed":$watch}"""
            }.andExpect { status { isOk() } }.andReturn().response
            return mapper.readTree(result.contentAsByteArray).get("id").asLong()
        }
        val own = create(first, false)
        val other = create(second, true)
        assertNotEquals(own, other)
        val legacy = logs.save(SectorLog(userId = user.id, fullName = "Общее имя")).id

        for ((bearer, id) in listOf(first to own, second to other)) {
            for (prefix in listOf("/api", "/api/me")) {
                for (path in listOf("/sector-logs", "/sector-logs/search?name=имя")) {
                    mockMvc.get(prefix + path) { header("Authorization", bearer) }.andExpect {
                        status { isOk() }
                        jsonPath("$.length()") { value(1) }
                        jsonPath("$[0].id") { value(id.toInt()) }
                    }
                }
                mockMvc.get("$prefix/dashboard") { header("Authorization", bearer) }.andExpect {
                    status { isOk() }
                    jsonPath("$.totalResidents") { value(1) }
                    jsonPath("$.totalPritons") { value(if (id == own) 0 else 1) }
                }
            }
        }
        for (id in listOf(other, legacy, -1L)) {
            mockMvc.delete("/api/sector-logs/$id") { header("Authorization", first) }
                .andExpect { status { isForbidden() } }
        }
        mockMvc.delete("/api/me/sector-logs/$other") { header("Authorization", second) }
            .andExpect { status { isForbidden() } }
        assertEquals(true, logs.existsById(other))
        assertEquals(true, logs.existsById(own))
        assertEquals(true, logs.existsById(legacy))
    }

    @Test
    fun `статистика учитывает населённый пункт и план сотрудника`() {
        user = userRepository.saveAndFlush(user.copy(totalAssigned = 8))
        logs.saveAll(listOf(
            SectorLog(ownerId = user.id, region = "Область", city = "Первый", street = "Центральная", house = "1"),
            SectorLog(ownerId = user.id, region = "Область", city = "Второй", street = "Центральная", house = "1"),
            SectorLog(ownerId = user.id, region = "Область", city = " Первый ", street = "Центральная", house = "1"),
            SectorLog(ownerId = user.id)
        ))
        mockMvc.get("/api/me/dashboard") { header("Authorization", token) }.andExpect {
            status { isOk() }
            jsonPath("$.totalResidents") { value(4) }
            jsonPath("$.totalApartments") { value(2) }
            jsonPath("$.percent") { value(50) }
        }
    }

    @Test
    fun `новые поля карточки сохраняются и возвращаются сотруднику`() {
        mockMvc.post("/api/me/sector-logs") {
            header("Authorization", token)
            contentType = MediaType.APPLICATION_JSON
            content = """{"house":"8","apartment":"4","premisesStatus":"RESIDENTIAL","sex":"FEMALE"}"""
        }.andExpect { status { isOk() } }
        mockMvc.get("/api/me/sector-logs") { header("Authorization", token) }.andExpect {
            jsonPath("$[0].apartment") { value("4") }
            jsonPath("$[0].sex") { value("FEMALE") }
            jsonPath("$[0].premisesStatus") { value("RESIDENTIAL") }
        }
        mockMvc.get("/api/me/dashboard") { header("Authorization", token) }.andExpect {
            jsonPath("$.supportsPremisesDetails") { value(true) }
        }
    }

    @Test
    fun `автор записи определяется сервером`() {
        mockMvc.post("/api/sector-logs") {
            header("Authorization", token)
            contentType = MediaType.APPLICATION_JSON
            content = """{"id":9999,"userId":9999,"fullName":"Тест"}"""
        }.andExpect {
            status { isOk() }
            jsonPath("$.userId") { value(user.id.toInt()) }
        }
    }

    @Test
    fun `повтор создания с тем же UUID возвращает одну запись`() {
        val authorization = token
        val count = logs.count()
        val key = java.util.UUID.randomUUID()
        fun create(): Long {
            val response = mockMvc.post("/api/sector-logs") {
                header("Authorization", authorization)
                contentType = MediaType.APPLICATION_JSON
                content = """{"clientRequestId":"$key","fullName":"Тест"}"""
            }.andExpect { status { isOk() } }.andReturn().response
            return mapper.readTree(response.contentAsByteArray).get("id").asLong()
        }
        assertEquals(create(), create())
        assertEquals(count + 1, logs.count())
    }

    @Test
    fun `миграция сохраняет вход и удаляет прежний пароль`() {
        val account = userRepository.saveAndFlush(User(login = "legacy", legacyPassword = "secret"))
        entities.clear()
        migration.run()
        entities.clear()
        val migrated = userRepository.findById(account.id).orElseThrow()
        assertEquals("", migrated.legacyPassword)
        assertNotEquals(user.passwordHash, migrated.passwordHash)
        migration.run()
        entities.clear()
        assertEquals(migrated.passwordHash, userRepository.findById(account.id).orElseThrow().passwordHash)
        for ((password, expectedStatus) in listOf("secret" to 200, "wrong" to 401)) {
            mockMvc.post("/api/auth/login") {
                contentType = MediaType.APPLICATION_JSON
                content = """{"login":"legacy","password":"$password"}"""
            }.andExpect { status { isEqualTo(expectedStatus) } }
        }
    }

    @Test
    fun `повторный выход отзывает только указанную сессию`() {
        val first = token
        val second = token
        repeat(2) {
            mockMvc.post("/api/auth/logout") {
                header("Authorization", first)
            }.andExpect { status { isNoContent() } }
        }
        mockMvc.get("/api/profile") {
            header("Authorization", first)
        }.andExpect { status { isUnauthorized() } }
        mockMvc.get("/api/profile") {
            header("Authorization", second)
        }.andExpect { status { isOk() } }
    }

    @Test
    fun `старый токен существующего пользователя отклоняется`() {
        mockMvc.get("/api/profile") {
            header("Authorization", "Bearer jwt_token_${user.id}")
        }.andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `новый пользователь получает пустой профиль с ФИО из учётной записи`() {
        mockMvc.get("/api/profile") {
            header("Authorization", token)
        }.andExpect {
            status { isOk() }
            jsonPath("$.fullName") { value("Петров П.П.") }
            jsonPath("$.rank") { value("") }
            jsonPath("$.totalAssigned") { value(0) }
        }
    }

    @Test
    fun `профиль сохраняется и возвращается`() {
        val token = this.token
        mockMvc.put("/api/profile") {
            header("Authorization", token)
            contentType = MediaType.APPLICATION_JSON
            content = """
                {"fullName":" Тестовый Сотрудник ","rank":"майор милиции",
                 "position":"участковый инспектор милиции","department":"Круглянский РОВД",
                 "totalAssigned":10}
            """.trimIndent()
        }.andExpect {
            status { isOk() }
            jsonPath("$.fullName") { value("Тестовый Сотрудник") }
        }

        mockMvc.get("/api/profile") {
            header("Authorization", token)
        }.andExpect {
            status { isOk() }
            jsonPath("$.rank") { value("майор милиции") }
            jsonPath("$.position") { value("участковый инспектор милиции") }
            jsonPath("$.department") { value("Круглянский РОВД") }
            jsonPath("$.totalAssigned") { value(10) }
        }

        // ФИО обновляется и в учётной записи — его возвращает /api/auth/login.
        assertEquals("Тестовый Сотрудник", userRepository.findById(user.id).get().fullName)
    }

    @Test
    fun `пустое ФИО не затирает имя учётной записи`() {
        mockMvc.put("/api/profile") {
            header("Authorization", token)
            contentType = MediaType.APPLICATION_JSON
            content = """{"fullName":"","totalAssigned":5}"""
        }.andExpect {
            status { isOk() }
            jsonPath("$.fullName") { value("Петров П.П.") }
            jsonPath("$.totalAssigned") { value(5) }
        }
    }

    @Test
    fun `отрицательное количество лиц отклоняется`() {
        mockMvc.put("/api/profile") {
            header("Authorization", token)
            contentType = MediaType.APPLICATION_JSON
            content = """{"fullName":"Петров П.П.","totalAssigned":-1}"""
        }.andExpect { status { isBadRequest() } }
    }

    @Test
    fun `профиль одного пользователя не меняет другого`() {
        val other = userRepository.save(User(login = "other", passwordHash = passwords.encode("x"), fullName = "Сидоров С.С."))

        mockMvc.put("/api/profile") {
            header("Authorization", token)
            contentType = MediaType.APPLICATION_JSON
            content = """{"fullName":"Петров П.П.","totalAssigned":42}"""
        }.andExpect { status { isOk() } }

        assertEquals(null, userRepository.findById(other.id).get().totalAssigned)
    }
}

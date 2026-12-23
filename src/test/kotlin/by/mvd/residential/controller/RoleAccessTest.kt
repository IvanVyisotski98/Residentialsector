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
    @Autowired lateinit var second: by.mvd.residential.security.SecondFactor
    @Autowired lateinit var factors: by.mvd.residential.repository.FactorRepository
    private val secret = mutableMapOf<AccessRole, String>()

    private fun enrollFixture(role: AccessRole): String {
        val person = users.findById(roles.getValue(role).id).get()
        val key = second.prepare(person, "role-test")
        factors.saveAndFlush(EmployeeFactor(person.id, key.sealed, "", -1))
        secret[role] = key.secret
        return dev.samstevens.totp.code.DefaultCodeGenerator().generate(key.secret, java.time.Instant.now().epochSecond/30)
    }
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
        val code = secret[role]?.let { dev.samstevens.totp.code.DefaultCodeGenerator().generate(it, java.time.Instant.now().epochSecond/30 + 1) } ?: ""
        val result = mvc.post("/web/session") {
            header("X-Journal-Request", "1")
            contentType = APPLICATION_JSON
            content = """{"login":"role-${role.name}","password":"role-test","code":"$code"}"""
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

    @Test
    fun populationScopeAndConflicts() {
        val scope = mapOf(AccessRole.OFFICER to 1, AccessRole.DISTRICT_HEAD to 2,
            AccessRole.REGION to 3, AccessRole.MINISTRY to 5)
        for ((role, count) in scope) {
            val current = login(role)
            mvc.post("/web/population/search") {
                session = current; header("X-Journal-Request", "1"); contentType = APPLICATION_JSON; content = "{}"
            }.andExpect { status { isOk() }; jsonPath("$.total") { value(count) } }
            val auth = token(role)
            if (role.supervisor) mvc.post("/api/me/review/population/search") {
                header("Authorization", auth); contentType = APPLICATION_JSON; content = "{}"
            }.andExpect { status { isOk() }; jsonPath("$.total") { value(count) } }
            for ((index, row) in entries.withIndex()) {
                val id = row.ownerId!!
                val before = users.findById(id).get().totalAssigned ?: 0
                val payload = """{"expected":$before,"total":${before+1}}"""
                mvc.put("/web/population/$id") {
                    session = current; header("X-Journal-Request","1"); contentType = APPLICATION_JSON; content = payload
                }.andExpect { status { if (index < count) isOk() else isNotFound() } }
                mvc.put("/api/me/review/population/$id") {
                    header("Authorization", auth); contentType = APPLICATION_JSON
                    content = """{"expected":${before+1},"total":${before+2}}"""
                }.andExpect { status {
                    if (!role.supervisor) isForbidden() else if (index < count) isOk() else isNotFound()
                } }
                val change = if (index >= count) 0 else if (role.supervisor) 2 else 1
                assertEquals(before+change, users.findById(id).get().totalAssigned ?: 0)
            }
        }
        val id = entries.first().ownerId!!
        val current = login(AccessRole.REGION)
        fun update(body: String, who: MockHttpSession = current) = mvc.put("/web/population/$id") {
            session = who; header("X-Journal-Request","1"); contentType = APPLICATION_JSON; content = body
        }
        update("""{"expected":0,"total":22}""").andExpect { status { isConflict() } }
        update("""{"expected":0,"total":1000001}""").andExpect { status { isBadRequest() } }
        update("""{"expected":0}""").andExpect { status { isBadRequest() } }
        update("""{"expected":7,"total":22}""",login(AccessRole.ADMIN)).andExpect { status { isForbidden() } }
        mvc.put("/api/profile") {
            header("Authorization",token(AccessRole.OFFICER)); contentType = APPLICATION_JSON
            content = """{"previousAssigned":0,"totalAssigned":22,"position":"Участковый"}"""
        }.andExpect { status { isOk() }; jsonPath("$.totalAssigned") { value(7) } }
    }

    @Test
    fun onlyWebAdministratorCanRemoveRecordsOrCitizenFields() {
        val officer = roles.getValue(AccessRole.OFFICER)
        val uuid = java.util.UUID.randomUUID()
        val log = logs.saveAndFlush(SectorLog(ownerId = officer.id, fullName = "Пример",
            clientRequestId = uuid, phone = "123", notes = "Тест", birthDate = "01.01.2000", sex = CitizenSex.MALE,
            workPlace = "Тест", residentsInfo = "Тест", street = "Улица", house = "7", hasWeapon = true))
        val path = "/web/accounts/${officer.id}/records"
        fun remove(who: MockHttpSession, key: Long, suffix: String = "") = mvc.delete("$path/$key$suffix") {
            session = who; header("X-Journal-Request","1")
        }
        for (role in AccessRole.entries.filterNot { it == AccessRole.ADMIN }) {
            val current = login(role)
            remove(current,log.id).andExpect { status { isForbidden() } }
            remove(current,log.id,"/citizen").andExpect { status { isForbidden() } }
            mvc.post("$path/search") {
                session = current; header("X-Journal-Request","1"); contentType = APPLICATION_JSON; content = "{}"
            }.andExpect { status { isForbidden() } }
        }
        val admin = login(AccessRole.ADMIN)
        mvc.post("$path/search") {
            session = admin; header("X-Journal-Request","1"); contentType = APPLICATION_JSON
            content = """{"query":"Пример"}"""
        }.andExpect {
            status { isOk() }; jsonPath("$.total") { value(1) }
            jsonPath("$.records[0].phone") { doesNotExist() }
        }
        mvc.delete("$path/${log.id}") { session = admin }.andExpect { status { isForbidden() } }
        remove(admin,entries[1].id).andExpect { status { isNotFound() } }
        remove(admin,log.id,"/citizen").andExpect { status { isNoContent() } }
        val cleared = logs.findById(log.id).get()
        assertTrue(listOf(cleared.fullName,cleared.phone,cleared.workPlace,cleared.birthDate,
            cleared.notes,cleared.residentsInfo).all { it.isEmpty() })
        assertFalse(cleared.hasWeapon)
        assertEquals(null,cleared.sex)
        assertEquals("7",cleared.house)
        remove(admin,log.id).andExpect { status { isNoContent() } }
        val auth = token(AccessRole.OFFICER)
        mvc.post("/api/me/sector-logs") {
            header("Authorization",auth); contentType = APPLICATION_JSON
            content = """{"clientRequestId":"$uuid","fullName":"Пример"}"""
        }.andExpect { status { isOk() }; jsonPath("$.id") { value(log.id.toInt()) } }
        assertFalse(logs.existsById(log.id))
        assertTrue(logs.existsById(entries[1].id))
    }

    private fun access(admin: MockHttpSession, user: User, export: Boolean = false,
                       entry: Boolean = false, role: AccessRole = user.accessRole): ResultActionsDsl {
        val area = if (role == AccessRole.MINISTRY) null else "A"
        val local = role == AccessRole.DISTRICT_HEAD || role == AccessRole.OFFICER
        val dto = AccessChange(Assignment(user.login, user.fullName, role, "Отдел", area, if (local) "1" else null),
            user.accessVersion, entry, export)
        return mvc.put("/web/accounts/${user.id}/access") {
            session = admin; header("X-Journal-Request","1"); contentType = APPLICATION_JSON
            content = mapper.writeValueAsString(dto)
        }
    }

    private fun excel(who: MockHttpSession, body: String = """{"category":"RESIDENTS"}""", code: String = "") =
        mvc.post("/web/records/excel") {
            session = who; header("X-Journal-Request","1"); contentType = APPLICATION_JSON
            content = """{"filters":$body,"filePassword":"test-workbook-password","password":"role-test","code":"$code"}"""
        }

    private fun worksheet(bytes: ByteArray): String {
        val clear = org.apache.poi.poifs.filesystem.POIFSFileSystem(bytes.inputStream()).use { fs ->
            val info = org.apache.poi.poifs.crypt.EncryptionInfo(fs)
            assertEquals(org.apache.poi.poifs.crypt.EncryptionMode.agile, info.encryptionMode)
            assertEquals(256, info.header.keySize)
            val reader = info.decryptor
            assertTrue(reader.verifyPassword("test-workbook-password"))
            reader.getDataStream(fs).use { it.readBytes() }
        }
        java.util.zip.ZipInputStream(clear.inputStream()).use { input ->
            while (true) {
                val part = input.nextEntry ?: break
                if (part.name == "xl/worksheets/sheet1.xml") return input.readBytes().toString(Charsets.UTF_8)
            }
        }
        error("Отсутствует лист")
    }

    @Test
    fun onlySupervisorsWithExplicitApprovalCanExportWithinScope() {
        val admin = login(AccessRole.ADMIN)
        excel(admin).andExpect { status { isForbidden() } }
        excel(login(AccessRole.OFFICER)).andExpect { status { isForbidden() } }
        access(admin, roles.getValue(AccessRole.OFFICER), true).andExpect { status { isForbidden() } }
        for ((role, count) in mapOf(AccessRole.DISTRICT_HEAD to 2, AccessRole.REGION to 3, AccessRole.MINISTRY to 5)) {
            val user = roles.getValue(role)
            val previous = login(role)
            excel(previous).andExpect { status { isForbidden() } }
            access(admin, user, true).andExpect { status { isNoContent() } }
            excel(previous).andExpect { status { isUnauthorized() } }
            val current = login(role)
            excel(current).andExpect { status { isEqualTo(428) } }
            val pin = enrollFixture(role)
            val file = excel(current, code = pin).andExpect {
                status { isOk() }
                header { string("Cache-Control", "no-store") }
                header { string("Content-Disposition", "attachment; filename=\"citizens.xlsx\"") }
            }.andReturn().response.contentAsByteArray
            val xml = worksheet(file)
            excel(current, code = pin).andExpect { status { isForbidden() } }
            assertFalse(xml.contains("Sample unowned"))
            entries.forEachIndexed { index, record -> assertEquals(index < count, xml.contains(record.fullName)) }
            access(admin,users.findById(user.id).get()).andExpect { status { isNoContent() } }
            excel(current).andExpect { status { isUnauthorized() } }
            excel(login(role)).andExpect { status { isForbidden() } }
        }
    }

    @Test
    fun excelContainsAllMatchingPagesAndLiteralTextAndAuditsCount() {
        val admin = login(AccessRole.ADMIN)
        val leader = roles.getValue(AccessRole.DISTRICT_HEAD)
        val officer = roles.getValue(AccessRole.OFFICER)
        access(admin,leader,true).andExpect { status { isNoContent() } }
        val head = login(AccessRole.DISTRICT_HEAD)
        for (i in 1..32) logs.save(SectorLog(ownerId = officer.id, fullName = "Гражданин $i", house = "$i",
            date = "10.10.2026", phone = "+01234", notes = "=1+2 & <x>", workPlace = "Тест", sex = CitizenSex.FEMALE))
        logs.save(SectorLog(ownerId = officer.id, fullName = "Гражданин 2", house = "2", date = "10.10.2026", notes = "Повтор"))
        logs.saveAndFlush(SectorLog(ownerId = officer.id, fullName = "Гражданин вчера", date = "01.01.2020"))
        val pin = enrollFixture(AccessRole.DISTRICT_HEAD)
        val result = excel(head, """{"category":"RESIDENTS","query":"Гражданин","from":"2026-10-10","through":"2026-10-10","page":1}""", pin)
            .andExpect { status { isOk() } }.andReturn().response
        mvc.post("/web/records/excel?expected=1") {
            session = head; header("X-Journal-Request","1"); contentType = APPLICATION_JSON
            content = """{"filters":{"category":"RESIDENTS"},"filePassword":"test-workbook-password"}"""
        }.andExpect { status { isConflict() } }
        mvc.post("/web/records/excel?part=-1") {
            session = head; header("X-Journal-Request","1"); contentType = APPLICATION_JSON
            content = """{"filters":{"category":"RESIDENTS"},"filePassword":"test-workbook-password"}"""
        }.andExpect { status { isBadRequest() } }
        mvc.post("/web/records/excel") {
            session = head; header("X-Journal-Request","1"); contentType = APPLICATION_JSON
            content = """{"filters":{"category":"RESIDENTS"}}"""
        }.andExpect { status { isUnprocessableEntity() } }
        val xml = worksheet(result.contentAsByteArray)
        assertTrue(xml.contains("A1:P33"))
        assertTrue(xml.contains("Повтор"))
        assertTrue(xml.contains("+01234") && xml.contains("=1+2 &amp; &lt;x&gt;"))
        assertFalse(xml.contains("<f>") || xml.contains("вчера") || xml.contains("Sample"))
        excel(head, """{"category":"RESIDENTS","query":"Неттакого"}""").andExpect { status { isNoContent() } }
        excel(head, """{"category":"ALL"}""").andExpect { status { isBadRequest() } }
        fun auditAs(who: MockHttpSession) = mvc.post("/web/accounts/activity/search") {
            session = who; header("X-Journal-Request","1"); contentType = APPLICATION_JSON
            content = """{"login":"${leader.login}","operation":"EXPORT"}"""
        }
        auditAs(head).andExpect { status { isForbidden() } }
        val history = auditAs(admin).andExpect {
            status { isOk() }; jsonPath("$.total") { value(1) }; jsonPath("$.rows[0].amount") { value(32) }
        }.andReturn().response.contentAsString
        assertFalse(history.contains("Гражданин") || history.contains("+01234") || history.contains("role-test"))
    }

    @Test
    fun entryPermissionAppliesOnBothRoutesAndRetriesAreCountedOnce() {
        val admin = login(AccessRole.ADMIN)
        val officer = roles.getValue(AccessRole.OFFICER)
        val api = token(AccessRole.OFFICER)
        fun add(path: String, bearer: String, key: String) = mvc.post(path) {
            header("Authorization",bearer); contentType = APPLICATION_JSON
            content = """{"fullName":"Ввод","clientRequestId":"$key"}"""
        }
        val key = java.util.UUID.randomUUID().toString()
        add("/api/sector-logs",api,key).andExpect { status { isOk() } }
        add("/api/me/sector-logs",api,key).andExpect { status { isOk() } }
        access(admin,officer,entry = false).andExpect { status { isNoContent() } }
        add("/api/sector-logs",api,key).andExpect { status { isUnauthorized() } }
        val renewed = "Bearer " + sessions.issue(users.findById(officer.id).get())
        for (path in listOf("/api/sector-logs","/api/me/sector-logs"))
            add(path,renewed,java.util.UUID.randomUUID().toString()).andExpect { status { isForbidden() } }
        mvc.post("/web/accounts/activity/search") {
            session = admin; header("X-Journal-Request","1"); contentType = APPLICATION_JSON
            content = """{"login":"${officer.login}","operation":"ENTRY"}"""
        }.andExpect { status { isOk() }; jsonPath("$.total") { value(1) } }
        access(admin,officer,entry = true).andExpect { status { isConflict() } }
        access(admin,users.findById(officer.id).get(), role = AccessRole.REGION)
            .andExpect { status { isUnprocessableContent() } }
    }

    @Test
    fun onlyAdminMayChangeRolesAndNoOneCanPromoteToAdmin() {
        val admin = login(AccessRole.ADMIN)
        val region = login(AccessRole.REGION)
        val leader = roles.getValue(AccessRole.REGION)
        access(region,leader,true).andExpect { status { isForbidden() } }
        access(admin,leader,role = AccessRole.ADMIN).andExpect { status { isForbidden() } }
        access(admin,roles.getValue(AccessRole.ADMIN),role = AccessRole.MINISTRY).andExpect { status { isForbidden() } }
        access(admin,leader,role = AccessRole.DISTRICT_HEAD).andExpect { status { isNoContent() } }
        assertEquals(AccessRole.DISTRICT_HEAD, users.findById(leader.id).get().accessRole)
        mvc.get("/web/accounts/activity") { session = admin; header("X-Journal-Request","1") }
            .andExpect { status { isOk() }; jsonPath("$.operations.ENTRY") { exists() } }
        mvc.post("/web/accounts/search") {
            session = admin; header("X-Journal-Request","1"); contentType = APPLICATION_JSON
            content = """{"role":"DISTRICT_HEAD","query":"role-REGION"}"""
        }.andExpect { status { isOk() }; jsonPath("$.total") { value(1) } }
    }
}

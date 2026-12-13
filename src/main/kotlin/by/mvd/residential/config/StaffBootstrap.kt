package by.mvd.residential.config

import by.mvd.residential.controller.Assignment
import by.mvd.residential.model.entity.AccessRole
import by.mvd.residential.repository.UserRepository
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.CommandLineRunner
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.util.Base64

// Однократная загрузка назначений из закрытого окружения сервера.
// Открытых паролей, встроенных учётных записей и публичного маршрута импорта нет.
class StaffEntry(val assignment: Assignment, val hash: String? = null, val existing: Boolean = false)

@Component
class StaffBootstrap(
    private val users: UserRepository,
    private val mapper: ObjectMapper,
    @Value("\${STAFF_IMPORT_B64:}") private val input: String
) : CommandLineRunner {
    @Transactional
    override fun run(vararg args: String) {
        if (input.isBlank()) return
        val entries = try {
            mapper.readValue(Base64.getDecoder().decode(input), Array<StaffEntry>::class.java)
        } catch (_: Exception) {
            error("Invalid staff import format")
        }
        require(entries.size in 1..50 && entries.map { it.assignment.login }.distinct().size == entries.size)
        val newHashes = entries.filterNot { it.existing }.map { it.hash }
        require(newHashes.distinct().size == newHashes.size)
        var added = 0
        var assigned = 0
        for (entry in entries) {
            val a = entry.assignment
            val previous = users.findByLogin(a.login)
            if (entry.existing) {
                // Только первое назначение территории действующему участковому.
                require(entry.hash == null && a.role == AccessRole.OFFICER && previous?.accessRole == AccessRole.OFFICER)
                val officer = requireNotNull(previous)
                val target = a.account("")
                if (officer.accessUnit == null) {
                    check(users.assignLegacyOfficer(officer.id, target.accessUnit!!, target.accessRegion!!, target.accessDistrict!!) == 1)
                    assigned++
                } else {
                    check(officer.accessUnit == target.accessUnit && officer.accessRegion == target.accessRegion &&
                        officer.accessDistrict == target.accessDistrict)
                }
                continue
            }
            val hash = requireNotNull(entry.hash)
            require(hash.matches(Regex("v1:[0-9a-f]{32}:[0-9a-f]{64}")))
            val target = a.account(hash)
            if (previous != null) {
                // Повторный запуск не меняет ни пароль, ни ранее выданные права.
                check(previous.accessRole == target.accessRole && previous.accessUnit == target.accessUnit &&
                    previous.accessRegion == target.accessRegion && previous.accessDistrict == target.accessDistrict &&
                    previous.passwordHash == hash) { "Staff login already in use" }
            } else {
                users.saveAndFlush(target)
                added++
            }
        }
        LoggerFactory.getLogger(StaffBootstrap::class.java).info("Staff import completed: added={}, assigned={}", added, assigned)
    }
}

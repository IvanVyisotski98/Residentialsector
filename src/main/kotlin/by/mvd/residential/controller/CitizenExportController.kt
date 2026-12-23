package by.mvd.residential.controller

import by.mvd.residential.model.entity.*
import by.mvd.residential.repository.*
import by.mvd.residential.service.CitizenWorkbook
import by.mvd.residential.service.EncryptedWorkbook
import by.mvd.residential.security.Notices
import by.mvd.residential.security.EmployeeCredentials
import by.mvd.residential.dto.LoginRequest
import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.Valid
import org.springframework.data.domain.PageRequest
import org.springframework.http.*
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*

class ExportRequest(@field:Valid val filters: JournalSearch? = null, val filePassword: String = "",
                    val password: String = "", val code: String = "")

@RestController
@RequestMapping("/web/records")
class CitizenExportController(private val users: UserRepository, private val logs: SectorLogRepository,
                              private val audit: ActivityLog, private val notices: Notices,
                              private val credentials: EmployeeCredentials, private val factors: FactorRepository) {
    // Только актуальные карточки жителей. Идентификаторы и территория от клиента не принимаются.
    @PostMapping("/excel", consumes = ["application/json"])
    @Transactional
    fun download(request: HttpServletRequest, @Valid @RequestBody export: ExportRequest,
                 @RequestParam(required = false) part: Int?, @RequestParam(required = false) expected: Long?): ResponseEntity<ByteArray> {
        val user = users.webEmployee(request)
        if (!user.accessRole.supervisor || !user.exportEnabled) {
            audit.write(user, Operation.EXPORT_DENIED)
            notices.add(user.login, "Попытка выгрузки Excel без разрешения.", group = true)
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build()
        }
        val input = export.filters ?: return ResponseEntity.badRequest().build()
        val password = export.filePassword
        if (password.length !in 16..64 || password.isBlank() || password != password.trim() ||
            password.any(Char::isISOControl) || password == export.password)
            return ResponseEntity.unprocessableContent().build()
        if (input.category != JournalCategory.RESIDENTS ||
            (input.from != null && input.through != null && input.from > input.through))
            return ResponseEntity.badRequest().build()

        val filter = journalEntries(user, input.query, input.status, input.from, input.through, input.order)
            .and(inCategory(user, JournalCategory.RESIDENTS))
        val limit = 10000
        if (part != null && part !in 0..214747) return ResponseEntity.badRequest().build()
        val page = logs.findAll(filter, PageRequest.of(part ?: 0, limit))
        if (expected != null && expected != page.totalElements)
            return ResponseEntity.status(HttpStatus.CONFLICT).build()
        if (page.totalElements > limit && part == null) return ResponseEntity.status(413).build()
        val records = page.content
        if (records.isEmpty()) return ResponseEntity.noContent().build()
        if (!factors.existsById(user.id)) return ResponseEntity.status(HttpStatus.PRECONDITION_REQUIRED).build()
        // Резервный код восстанавливает вход, но не разрешает экспорт.
        if (!export.code.matches(Regex("[0-9]{6}")) ||
            credentials.authenticate(LoginRequest(user.login, export.password, export.code))?.id != user.id) {
            audit.write(user, Operation.EXPORT_DENIED, description = "Не подтверждён второй фактор выгрузки")
            notices.add(user.login, "Не подтверждена выгрузка Excel. Проверьте действия сотрудника.", group = true)
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build()
        }
        val file = EncryptedWorkbook.protect(CitizenWorkbook.write(records), password)
        if (records.size >= 1000) notices.add(user.login, "Крупная выгрузка Excel. Записей — ${records.size}.")
        audit.write(user, Operation.EXPORT, amount = records.size,
            description = "Зашифрованный файл · часть ${page.number + 1} из ${page.totalPages}")
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"citizens.xlsx\"")
            .contentLength(file.size.toLong()).body(file)
    }
}

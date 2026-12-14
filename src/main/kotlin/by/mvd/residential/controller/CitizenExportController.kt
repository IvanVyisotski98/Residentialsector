package by.mvd.residential.controller

import by.mvd.residential.model.entity.*
import by.mvd.residential.repository.*
import by.mvd.residential.service.CitizenWorkbook
import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.Valid
import org.springframework.data.domain.PageRequest
import org.springframework.http.*
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/web/records")
class CitizenExportController(private val users: UserRepository, private val logs: SectorLogRepository,
                              private val audit: ActivityLog) {
    // Только актуальные карточки жителей. Идентификаторы и территория от клиента не принимаются.
    @PostMapping("/excel", consumes = ["application/json"])
    @Transactional
    fun download(request: HttpServletRequest, @Valid @RequestBody input: JournalSearch,
                 @RequestParam(required = false) part: Int?, @RequestParam(required = false) expected: Long?): ResponseEntity<ByteArray> {
        val user = users.webEmployee(request)
        if (!user.accessRole.supervisor || !user.exportEnabled) {
            audit.write(user, Operation.EXPORT_DENIED)
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build()
        }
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
        val file = CitizenWorkbook.write(records)
        audit.write(user, Operation.EXPORT, amount = records.size,
            description = if (page.totalPages > 1) "Часть ${page.number + 1} из ${page.totalPages}" else null)
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"citizens.xlsx\"")
            .contentLength(file.size.toLong()).body(file)
    }
}

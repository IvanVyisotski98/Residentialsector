package by.mvd.residential.security

import by.mvd.residential.model.entity.SecurityNotice
import by.mvd.residential.repository.NoticeRepository
import org.springframework.stereotype.Service
import java.time.Instant

@Service
class Notices(private val notices: NoticeRepository) {
    // Только подтверждённый логин из справочника и описание события без параметров запроса.
    fun add(login: String, reason: String, group: Boolean = false) {
        if (group && notices.existsBySubjectAndReasonAndOccurredAtAfter(login, reason, Instant.now().minusSeconds(300))) return
        notices.save(SecurityNotice(subject = login, reason = reason))
    }
}

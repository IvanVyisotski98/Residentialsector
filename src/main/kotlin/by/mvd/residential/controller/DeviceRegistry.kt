package by.mvd.residential.controller

import by.mvd.residential.model.entity.*
import by.mvd.residential.repository.ApiSessionRepository
import by.mvd.residential.repository.UserRepository
import jakarta.servlet.http.*
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private const val DEVICE = "journal.device"
data class ActiveDevice(val ref: String, val login: String, val label: String, val started: Instant?,
                        val expires: Instant, val current: Boolean)

@Service
class DeviceRegistry(private val mobile: ApiSessionRepository, private val users: UserRepository,
                     private val audit: ActivityLog) {
    private val browsers = ConcurrentHashMap<String, Browser>()
    private inner class Browser(val session: HttpSession, val owner: Long, val label: String) : HttpSessionBindingListener {
        val ref = UUID.randomUUID().toString()
        override fun valueUnbound(event: HttpSessionBindingEvent) { browsers.remove(ref, this) }
    }

    fun register(session: HttpSession, id: Long, agent: String) {
        val os = listOf("Android", "iPhone", "iPad", "Windows", "Macintosh", "Linux").firstOrNull(agent::contains)
        val browser = when {
            "Edg/" in agent -> "Edge"
            "Firefox/" in agent -> "Firefox"
            "Chrome/" in agent -> "Chrome"
            "Safari/" in agent -> "Safari"
            else -> "Браузер"
        }
        val entry = Browser(session, id, listOfNotNull(browser, os).joinToString(" · "))
        session.setAttribute(DEVICE, entry)
        browsers[entry.ref] = entry
    }

    @Transactional
    fun list(viewer: User, current: HttpSession, filter: String): List<ActiveDevice> {
        val owner = when {
            viewer.accessRole != AccessRole.ADMIN -> viewer.id
            filter.isBlank() -> null
            else -> users.findByLogin(filter)?.id ?: return emptyList()
        }
        val time = Instant.now()
        val native = mobile.active(time, owner)
        val web = browsers.values.filter { owner == null || it.owner == owner }
        val people = users.findAllById((native.map { it.userId } + web.map { it.owner }).distinct())
            .filter { it.validAccess() }.associateBy { it.id }
        val thisBrowser = current.getAttribute(DEVICE)
        val rows = web.mapNotNull { item ->
            val employee = people[item.owner] ?: return@mapNotNull null
            try {
                val s = item.session
                val expiry = Instant.ofEpochMilli(s.lastAccessedTime).plusSeconds(s.maxInactiveInterval.toLong())
                if (s.getAttribute(WEB_VERSION) != employee.accessVersion || expiry <= time) null
                else ActiveDevice(item.ref, employee.login, item.label, Instant.ofEpochMilli(s.creationTime), expiry, item === thisBrowser)
            } catch (_: IllegalStateException) { browsers.remove(item.ref, item); null }
        }
        val phones = native.mapNotNull { token ->
            val person = people[token.userId] ?: return@mapNotNull null
            // Сеансы предыдущего выпуска получают публичный идентификатор при первом просмотре.
            val ref = token.deviceRef ?: UUID.randomUUID().toString().also { token.deviceRef = it }
            val model = token.deviceLabel.orEmpty()
            ActiveDevice(ref, person.login, if (model.isBlank()) "Android" else "Android · $model",
                token.issuedAt, token.expiresAt, false)
        }
        return (rows + phones).sortedWith(compareByDescending<ActiveDevice> { it.current }.thenByDescending { it.started })
    }

    @Transactional
    fun revoke(viewer: User, current: HttpSession, ref: String) {
        val browser = browsers[ref]
        val token = if (browser == null) mobile.findByDeviceRef(ref) else null
        val owner = browser?.owner ?: token?.userId ?: throw ResponseStatusException(HttpStatus.NOT_FOUND)
        if (owner != viewer.id && viewer.accessRole != AccessRole.ADMIN) throw ResponseStatusException(HttpStatus.NOT_FOUND)
        if (browser != null && browser === current.getAttribute(DEVICE)) throw ResponseStatusException(HttpStatus.CONFLICT)
        val target = users.findById(owner).orElseThrow { ResponseStatusException(HttpStatus.NOT_FOUND) }
        if (browser != null) {
            try { browser.session.invalidate() } catch (_: IllegalStateException) { browsers.remove(ref, browser) }
        } else mobile.deleteToken(requireNotNull(token).tokenHash)
        audit.write(viewer, Operation.SESSION_END, target = target,
            description = if (browser != null) "Отозван сеанс браузера" else "Отозван сеанс Android")
    }
}

package by.mvd.residential.controller

import by.mvd.residential.dto.LoginRequest
import by.mvd.residential.model.entity.*
import by.mvd.residential.repository.*
import by.mvd.residential.security.*
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import jakarta.servlet.http.HttpServletRequest
import org.springframework.data.domain.PageRequest
import org.springframework.http.HttpStatus
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException
import java.net.URLEncoder
import java.time.Instant

private const val PENDING = "journal.pendingFactor"

class SetupRequest(val password: String, val code: String? = null)
class SetupResponse(val secret: String, val qr: List<String>)
class Confirmation(val code: String)
class DeviceSearch(val login: String = "")

@RestController
@RequestMapping("/web/security")
class AccountSecurityController(
    private val users: UserRepository, private val factors: FactorRepository,
    private val second: SecondFactor, private val credentials: EmployeeCredentials,
    private val devices: DeviceRegistry, private val notices: NoticeRepository
) {
    @GetMapping
    fun summary(request: HttpServletRequest): Map<String, Any> {
        val user = users.webEmployee(request)
        val factor = factors.findById(user.id).orElse(null)
        return mapOf("enabled" to (factor != null),
            "eligible" to (factor != null || user.accessRole != AccessRole.OFFICER),
            "remaining" to (factor?.recoveryHashes?.split(",")?.count { it.isNotBlank() } ?: 0),
            "unread" to unread(user))
    }

    private fun unread(user: User) =
        if (user.accessRole == AccessRole.ADMIN) notices.countByReviewedAtIsNull() else 0L

    @PostMapping("/setup", consumes = ["application/json"])
    fun setup(request: HttpServletRequest, @RequestBody data: SetupRequest): SetupResponse {
        val user = users.webEmployee(request)
        if (user.accessRole == AccessRole.OFFICER && !factors.existsById(user.id))
            throw ResponseStatusException(HttpStatus.FORBIDDEN)
        val verified = credentials.authenticate(LoginRequest(user.login, data.password, data.code))
        if (verified == null || verified.id != user.id || verified.accessVersion != user.accessVersion)
            throw ResponseStatusException(HttpStatus.FORBIDDEN)
        val pending = second.prepare(user, data.password)
        request.getSession(false).setAttribute(PENDING, pending)
        val label = URLEncoder.encode(user.login, Charsets.UTF_8).replace("+", "%20")
        val uri = "otpauth://totp/ResidentialSector:$label?secret=${pending.secret}&issuer=ResidentialSector&digits=6&period=30"
        val image = QRCodeWriter().encode(uri, BarcodeFormat.QR_CODE, 1, 1)
        val rows = List(image.height) { y -> buildString {
            for (x in 0 until image.width) append(if (image[x,y]) '1' else '0')
        } }
        return SetupResponse(pending.secret, rows)
    }

    @DeleteMapping("/setup")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun cancel(request: HttpServletRequest) {
        users.webEmployee(request)
        request.getSession(false).removeAttribute(PENDING)
    }

    @PostMapping("/confirm", consumes = ["application/json"])
    fun confirm(request: HttpServletRequest, @RequestBody data: Confirmation): List<String> {
        val user = users.webEmployee(request)
        val session = request.getSession(false)
        val pending = session.getAttribute(PENDING) as? PendingFactor ?: throw ResponseStatusException(HttpStatus.GONE)
        synchronized(pending) {
            if (++pending.checks > 5) {
                session.removeAttribute(PENDING)
                throw ResponseStatusException(HttpStatus.GONE)
            }
            val recovery = second.enable(user, pending, data.code.trim())
            session.removeAttribute(PENDING)
            request.changeSessionId()
            session.setAttribute(WEB_VERSION, user.accessVersion + 1)
            return recovery
        }
    }

    @PostMapping("/devices", consumes = ["application/json"])
    fun list(request: HttpServletRequest, @RequestBody filter: DeviceSearch): List<ActiveDevice> {
        val viewer = users.webEmployee(request)
        return devices.list(viewer, request.getSession(false), filter.login.trim().take(255))
    }

    @DeleteMapping("/devices/{ref}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun revoke(request: HttpServletRequest, @PathVariable ref: String) {
        val viewer = users.webEmployee(request)
        devices.revoke(viewer, request.getSession(false), ref)
    }

    @GetMapping("/notices")
    fun notifications(request: HttpServletRequest, @RequestParam(defaultValue = "false") reviewed: Boolean,
                      @RequestParam(defaultValue = "0") page: Int): List<SecurityNotice> {
        users.administrator(request)
        val slice = PageRequest.of(page.coerceIn(0, 1000000), 25)
        return if (reviewed) notices.findByReviewedAtIsNotNullOrderByOccurredAtDescIdDesc(slice)
            else notices.findByReviewedAtIsNullOrderByOccurredAtDescIdDesc(slice)
    }

    @Transactional
    @PutMapping("/notices/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun review(request: HttpServletRequest, @PathVariable id: Long) {
        val admin = users.administrator(request)
        val notice = notices.findById(id).orElseThrow { ResponseStatusException(HttpStatus.NOT_FOUND) }
        if (notice.reviewedAt == null) {
            notice.reviewedAt = Instant.now()
            notice.reviewedBy = admin.login
        }
    }
}

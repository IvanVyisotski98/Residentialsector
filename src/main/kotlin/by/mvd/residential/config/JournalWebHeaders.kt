package by.mvd.residential.config

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

@Component
class JournalWebHeaders : OncePerRequestFilter() {
    override fun shouldNotFilter(request: HttpServletRequest): Boolean {
        val path = request.requestURI.removePrefix(request.contextPath)
        return !(path == "/" || path == "/index.html" || path.startsWith("/journal/") || path.startsWith("/mobile/") ||
            path.startsWith("/web/") || path.startsWith("/api/"))
    }

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        response.setHeader("Cache-Control", "no-store")
        response.setHeader("X-Content-Type-Options", "nosniff")
        response.setHeader("Referrer-Policy", "no-referrer")
        response.setHeader("Cross-Origin-Resource-Policy", "same-origin")
        response.setHeader("Permissions-Policy", "camera=(), microphone=(), geolocation=()")
        response.setHeader("X-Frame-Options", "DENY")
        response.setHeader("Content-Security-Policy", "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'")
        val path = request.requestURI.removePrefix(request.contextPath)
        val web = path.startsWith("/web/")
        val site = request.getHeader("Sec-Fetch-Site")
        // Старые браузеры и нативный клиент могут не отправлять Fetch Metadata.
        if ((web && request.getHeader("X-Journal-Request") != "1") ||
            ((web || path.startsWith("/api/")) && site != null && site != "same-origin")) {
            response.status = HttpServletResponse.SC_FORBIDDEN
            return
        }
        chain.doFilter(request, response)
    }
}

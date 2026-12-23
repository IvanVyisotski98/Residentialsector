package by.mvd.residential.config

import by.mvd.residential.security.CurrentUserResolver
import by.mvd.residential.controller.SectorLogController
import by.mvd.residential.controller.ProfileController
import by.mvd.residential.controller.DashboardController
import by.mvd.residential.controller.AndroidReleaseController
import by.mvd.residential.controller.ReviewController
import by.mvd.residential.model.entity.AccessRole
import org.springframework.web.method.HandlerMethod
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpHeaders
import org.springframework.web.cors.CorsUtils
import org.springframework.web.servlet.HandlerInterceptor
import org.springframework.web.servlet.config.annotation.InterceptorRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

const val CURRENT_USER = "residential.currentUser"

@Configuration
class ApiAuthentication(private val sessions: CurrentUserResolver) : WebMvcConfigurer, HandlerInterceptor {
    override fun addInterceptors(registry: InterceptorRegistry) {
        registry.addInterceptor(this).addPathPatterns("/api/**")
            .excludePathPatterns("/api/auth/login", "/api/auth/logout")
    }

    override fun preHandle(request: HttpServletRequest, response: HttpServletResponse, handler: Any): Boolean {
        if (CorsUtils.isPreFlightRequest(request)) return true
        val user = sessions.resolve(request.getHeader(HttpHeaders.AUTHORIZATION))
        if (user == null) {
            response.status = HttpServletResponse.SC_UNAUTHORIZED
            return false
        }
        // Оба варианта маршрутов Android защищены одной проверкой.
        val controller = (handler as? HandlerMethod)?.beanType
        val allowed = when (controller) {
            SectorLogController::class.java, ProfileController::class.java, DashboardController::class.java ->
                user.accessRole == AccessRole.OFFICER
            ReviewController::class.java -> user.accessRole.supervisor
            AndroidReleaseController::class.java -> user.accessRole != AccessRole.ADMIN
            else -> false
        }
        if (!allowed) {
            response.status = HttpServletResponse.SC_FORBIDDEN
            return false
        }
        request.setAttribute(CURRENT_USER, user)
        return true
    }
}

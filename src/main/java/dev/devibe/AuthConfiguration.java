package dev.devibe;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
class AuthConfiguration implements WebMvcConfigurer {
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
                String method = request.getMethod();
                if (!method.equals("GET") && !method.equals("HEAD")
                        && !"1".equals(request.getHeader("X-DeVibe-Request"))) {
                    response.sendError(403, "Request verification failed.");
                    return false;
                }
                if (request.getRequestURI().startsWith("/api/auth/")) return true;
                var session = request.getSession(false);
                if (session == null || session.getAttribute(AuthController.ACCOUNT) == null) {
                    response.sendError(401, "Sign in to DeVibe.");
                    return false;
                }
                return true;
            }
        }).addPathPatterns("/api/**");
    }
}

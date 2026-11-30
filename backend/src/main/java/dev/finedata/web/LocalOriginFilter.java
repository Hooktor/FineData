package dev.finedata.web;

import java.io.IOException;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
class LocalOriginFilter extends OncePerRequestFilter {
    private final String origin;

    LocalOriginFilter(@Value("${finedata.browser-origin}") String origin) {
        this.origin = origin;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String browserOrigin = request.getHeader("Origin");
        String site = request.getHeader("Sec-Fetch-Site");
        String alternate = origin.replace("://localhost:", "://127.0.0.1:");
        if ((browserOrigin != null && !origin.equals(browserOrigin) && !alternate.equals(browserOrigin))
                || "cross-site".equals(site)) {
            response.setStatus(403);
            response.setContentType("application/problem+json");
            response.getWriter().write("{\"type\":\"about:blank\",\"title\":\"Forbidden\",\"status\":403,\"code\":\"ORIGIN_DENIED\"}");
            return;
        }
        if (request.getRequestURI().startsWith("/api/")) {
            response.setHeader("Cache-Control", "no-store");
        }
        chain.doFilter(request, response);
    }
}

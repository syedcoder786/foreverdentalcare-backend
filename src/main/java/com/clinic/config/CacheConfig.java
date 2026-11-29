package com.clinic.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.lang.NonNull;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Caches the public website's read-only content (site settings, pages, catalogue, doctors, testimonials, gallery) in
 * memory, so the busiest pages are served without touching the database. Configured in application.yml
 * (spring.cache.*): Caffeine, short TTL as a safety net.
 *
 * <p>Freshness: every admin write (any non-GET request under /api/admin, including a database switch) clears the
 * whole cache, so edits show on the website immediately. Patient bookings never change cached content, and slot
 * availability is never cached.
 */
@Configuration
@EnableCaching
public class CacheConfig {

    /** Single cache for all public content; entries are keyed by method + arguments. */
    public static final String PUBLIC = "public";

    @Bean
    OncePerRequestFilter publicCacheEvictionFilter(CacheManager cacheManager) {
        return new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response,
                                            @NonNull FilterChain chain)
                    throws ServletException, IOException {
                try {
                    chain.doFilter(request, response);
                } finally {
                    if (isAdminWrite(request)) {
                        Cache cache = cacheManager.getCache(PUBLIC);
                        if (cache != null) {
                            cache.clear();
                        }
                    }
                }
            }
        };
    }

    private static boolean isAdminWrite(HttpServletRequest request) {
        String method = request.getMethod();
        return !"GET".equals(method) && !"HEAD".equals(method) && !"OPTIONS".equals(method)
                && request.getRequestURI().startsWith("/api/admin");
    }
}

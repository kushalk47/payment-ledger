package com.kushalk.ledger.web;

import com.kushalk.ledger.domain.DomainException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Applies the rate limiter to POST /transfers only. */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final RateLimiter limiter;

    public WebConfig(RateLimiter limiter) {
        this.limiter = limiter;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                if (!"POST".equals(request.getMethod())) {
                    return true;
                }
                RateLimiter.Decision decision = limiter.tryAcquire(request.getRemoteAddr());
                if (!decision.allowed()) {
                    throw new DomainException.RateLimited(decision.retryAfterSeconds());
                }
                return true;
            }
        }).addPathPatterns("/transfers").excludePathPatterns("/error");
    }
}

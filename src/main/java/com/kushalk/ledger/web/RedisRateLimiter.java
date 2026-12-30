package com.kushalk.ledger.web;

import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Fixed-window counter in Redis: INCR the per-client key, set a TTL on the first hit.
 * Cheap and shared across instances. It allows up to 2x the limit across a window boundary,
 * which is acceptable here; a sliding window or token bucket would tighten it. If Redis is
 * unreachable the limiter fails open rather than blocking payments.
 */
@Component
public class RedisRateLimiter implements RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RedisRateLimiter.class);
    private static final Duration WINDOW = Duration.ofMinutes(1);

    private final StringRedisTemplate redis;
    private final int limitPerWindow;

    public RedisRateLimiter(StringRedisTemplate redis, @Value("${ledger.rate-limit.per-minute}") int limitPerWindow) {
        this.redis = redis;
        this.limitPerWindow = limitPerWindow;
    }

    @Override
    public Decision tryAcquire(String clientKey) {
        String key = "ratelimit:transfers:" + clientKey;
        try {
            Long count = redis.opsForValue().increment(key);
            if (count == null) {
                return Decision.permit();
            }
            if (count == 1) {
                redis.expire(key, WINDOW);
            }
            if (count > limitPerWindow) {
                Long ttl = redis.getExpire(key);
                return new Decision(false, ttl == null || ttl < 1 ? WINDOW.toSeconds() : ttl);
            }
            return Decision.permit();
        } catch (RuntimeException e) {
            log.warn("rate limiter unavailable, allowing request: {}", e.toString());
            return Decision.permit();
        }
    }
}

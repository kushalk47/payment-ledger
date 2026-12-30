package com.kushalk.ledger.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.kushalk.ledger.web.RedisRateLimiter;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

class RateLimitIT extends AbstractIntegrationTest {

    @Autowired StringRedisTemplate redis;

    @Test
    void windowCapsRequestsPerClient() {
        RedisRateLimiter limiter = new RedisRateLimiter(redis, 3);
        String client = "client-" + UUID.randomUUID();

        assertThat(limiter.tryAcquire(client).allowed()).isTrue();
        assertThat(limiter.tryAcquire(client).allowed()).isTrue();
        assertThat(limiter.tryAcquire(client).allowed()).isTrue();
        RedisRateLimiter.Decision blocked = limiter.tryAcquire(client);

        assertThat(blocked.allowed()).isFalse();
        assertThat(blocked.retryAfterSeconds()).isBetween(1L, 60L);
        assertThat(limiter.tryAcquire("other-" + client).allowed()).isTrue();
    }
}

package com.kushalk.ledger.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

@ExtendWith(MockitoExtension.class)
class RedisRateLimiterTest {

    @Mock StringRedisTemplate redis;
    @Mock ValueOperations<String, String> ops;

    private RedisRateLimiter limiter;

    @BeforeEach
    void setUp() {
        when(redis.opsForValue()).thenReturn(ops);
        limiter = new RedisRateLimiter(redis, 2);
    }

    @Test
    void firstHitSetsExpiryAndIsAllowed() {
        when(ops.increment("ratelimit:transfers:c1")).thenReturn(1L);
        assertThat(limiter.tryAcquire("c1").allowed()).isTrue();
        verify(redis).expire("ratelimit:transfers:c1", Duration.ofMinutes(1));
    }

    @Test
    void overTheLimitIsRejectedWithRetryAfter() {
        when(ops.increment("ratelimit:transfers:c1")).thenReturn(3L);
        when(redis.getExpire("ratelimit:transfers:c1")).thenReturn(42L);

        RateLimiter.Decision d = limiter.tryAcquire("c1");

        assertThat(d.allowed()).isFalse();
        assertThat(d.retryAfterSeconds()).isEqualTo(42);
    }

    @Test
    void failsOpenWhenRedisIsDown() {
        when(ops.increment("ratelimit:transfers:c1")).thenThrow(new RedisConnectionFailureException("down"));
        assertThat(limiter.tryAcquire("c1").allowed()).isTrue();
    }
}

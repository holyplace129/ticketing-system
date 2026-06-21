package com.ticketing.ticketingsystem.common.security;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.concurrent.TimeUnit;

@Repository
@RequiredArgsConstructor
public class RefreshTokenRepository {

    private static final String KEY_PREFIX = "refresh_token:";

    private final StringRedisTemplate redisTemplate;

    // jwt.refresh-token-expiry(ms)와 별개의 상수(7일)로 따로 관리되던 TTL을 같은 값을 보도록 통일.
    // 둘이 따로 박혀 있으면 한쪽만 바꿨을 때 어긋날 수 있다 — 특히 Redis TTL이 JWT 만료보다
    // 먼저 끝나면, 아직 유효기간이 남은 refreshToken인데도 REFRESH_TOKEN_NOT_FOUND로 잘못 거부된다.
    @Value("${jwt.refresh-token-expiry}")
    private long refreshTokenExpiryMs;

    public void save(Long userId, String refreshToken) {
        redisTemplate.opsForValue()
                .set(KEY_PREFIX + userId, refreshToken, refreshTokenExpiryMs, TimeUnit.MILLISECONDS);
    }

    public Optional<String> find(Long userId) {
        return Optional.ofNullable(
                redisTemplate.opsForValue().get(KEY_PREFIX + userId));
    }

    public void delete(Long userId) {
        redisTemplate.delete(KEY_PREFIX + userId);
    }
}

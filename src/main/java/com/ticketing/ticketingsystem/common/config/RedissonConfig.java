package com.ticketing.ticketingsystem.common.config;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.boot.autoconfigure.data.redis.RedisConnectionDetails;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RedissonConfig {

    /**
     * spring.data.redis.host/port를 직접 @Value로 읽지 않는 이유: 그렇게 하면 테스트에서
     * Testcontainers(@ServiceConnection)가 동적으로 띄운 Redis 포트를 무시하고 항상 yml에 적힌
     * 고정값(localhost:6379)만 본다 — RedisConnectionDetails는 두 경우 모두(고정 설정 / 테스트
     * 컨테이너 동적 설정) 올바른 값을 주는 Spring Boot 3.1+ 표준 추상화라 이걸 통해 읽는다.
     */
    @Bean
    public RedissonClient redissonClient(RedisConnectionDetails connectionDetails) {
        RedisConnectionDetails.Standalone standalone = connectionDetails.getStandalone();
        Config config = new Config();
        config.useSingleServer()
                .setAddress("redis://" + standalone.getHost() + ":" + standalone.getPort());
        return Redisson.create(config);
    }
}

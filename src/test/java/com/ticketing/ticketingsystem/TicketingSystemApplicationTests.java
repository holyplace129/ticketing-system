package com.ticketing.ticketingsystem;

import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.redis.core.StringRedisTemplate;

@SpringBootTest
class TicketingSystemApplicationTests {

    @MockBean
    StringRedisTemplate stringRedisTemplate;

    // 이 테스트는 "컨텍스트가 뜨는가"만 확인하는 거라 실제 Redis 연결이 필요 없다 — RedissonClient도
    // StringRedisTemplate처럼 모킹해야 한다. 안 그러면 로컬에 Redis가 실제로 떠 있을 때만 우연히
    // 통과하는 테스트가 된다 (실제로 그래서 한동안 숨어 있던 버그였다).
    @MockBean
    RedissonClient redissonClient;

    @Test
    void contextLoads() {
    }
}

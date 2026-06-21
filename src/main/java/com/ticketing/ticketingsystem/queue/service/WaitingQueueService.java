package com.ticketing.ticketingsystem.queue.service;

import com.ticketing.ticketingsystem.common.exception.CustomException;
import com.ticketing.ticketingsystem.common.exception.ErrorCode;
import com.ticketing.ticketingsystem.queue.dto.response.QueueStatusResponse;
import com.ticketing.ticketingsystem.seat.service.SeatHoldService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;

@Slf4j
@Service
@RequiredArgsConstructor
public class WaitingQueueService {

    private static final String QUEUE_KEY_PREFIX = "queue:";
    private static final String PASS_KEY_PREFIX  = "queue:pass:";
    private static final long   PASS_TTL_SECONDS = 600;

    @Value("${queue.max-active-users:100}")
    private int maxActiveUsers;

    private final StringRedisTemplate redisTemplate;
    private final SeatHoldService     seatHoldService;

    /** NX: 중복 호출 시 기존 순서 보호. ZREM 후 재진입 시엔 새 score → 맨 뒤 배치. */
    public QueueStatusResponse enter(Long performanceId, Long userId) {
        redisTemplate.opsForZSet()
                .addIfAbsent(queueKey(performanceId), userId.toString(),
                             (double) System.nanoTime());
        Long rank = redisTemplate.opsForZSet()
                .rank(queueKey(performanceId), userId.toString());
        if (rank == null) {
            return QueueStatusResponse.notInQueue();
        }
        return resolveStatus(performanceId, userId, rank);
    }

    /** rank < MAX 이면 pass token 발급(또는 TTL 갱신). */
    public QueueStatusResponse getStatus(Long performanceId, Long userId) {
        Long rank = redisTemplate.opsForZSet()
                .rank(queueKey(performanceId), userId.toString());
        if (rank == null) {
            return QueueStatusResponse.notInQueue();
        }
        return resolveStatus(performanceId, userId, rank);
    }

    /** 예매 완료 또는 사용자 명시적 이탈 시 호출. hold도 함께 해제. */
    public void remove(Long performanceId, Long userId) {
        redisTemplate.opsForZSet()
                .remove(queueKey(performanceId), userId.toString());
        redisTemplate.delete(passKey(performanceId, userId));
        try {
            seatHoldService.releaseByUser(performanceId, userId);
        } catch (Exception e) {
            log.warn("Seat hold release failed during queue removal. userId={}, performanceId={}",
                     userId, performanceId, e);
        }
    }

    /** 예매 API 진입 전 pass token 존재 여부 검증. pass token이 없으면 항상 예외. */
    public void validatePassToken(Long performanceId, Long userId) {
        if (!Boolean.TRUE.equals(redisTemplate.hasKey(passKey(performanceId, userId)))) {
            throw new CustomException(ErrorCode.QUEUE_ENTRY_REQUIRED);
        }
    }

    // ─── private ─────────────────────────────────────────────────────────

    private QueueStatusResponse resolveStatus(Long performanceId, Long userId, long rank) {
        if (rank < maxActiveUsers) {
            redisTemplate.opsForValue().set(
                    passKey(performanceId, userId),
                    "1",
                    Duration.ofSeconds(PASS_TTL_SECONDS)
            );
        }
        return QueueStatusResponse.of(rank, maxActiveUsers);
    }

    private String queueKey(Long performanceId) {
        return QUEUE_KEY_PREFIX + performanceId;
    }

    private String passKey(Long performanceId, Long userId) {
        return PASS_KEY_PREFIX + performanceId + ":" + userId;
    }
}

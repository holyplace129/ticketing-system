package com.ticketing.ticketingsystem.seat.service;

import com.ticketing.ticketingsystem.common.exception.CustomException;
import com.ticketing.ticketingsystem.common.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class SeatHoldService {

    public static final long HOLD_TTL_SECONDS = 300;

    private static final String HOLD_KEY_PREFIX      = "seat:hold:";
    private static final String USER_HOLD_KEY_PREFIX = "seat:hold:user:";

    private final StringRedisTemplate  redisTemplate;
    private final RedisScript<Long>    holdAcquireScript;
    private final RedisScript<Long>    holdReleaseScript;

    /**
     * 좌석 임시 점유 획득.
     * @return 1=성공, 2=이미 내 것(TTL 갱신), 0=타인 점유, -1=이미 다른 좌석 점유 중
     */
    public long acquire(Long performanceId, Long seatId, Long userId) {
        Long result = redisTemplate.execute(
                holdAcquireScript,
                List.of(holdKey(seatId), userHoldKey(performanceId, userId)),
                holdValue(performanceId, userId),
                seatId.toString(),
                String.valueOf(HOLD_TTL_SECONDS)
        );
        return result == null ? -2L : result;
    }

    /**
     * 좌석 hold 해제. DELETE /api/seats/{seatId}/hold 전용.
     * @return 1=성공, 0=타인 소유, -1=hold 없음
     */
    public long releaseByKeys(Long seatId, Long performanceId, Long userId) {
        Long result = redisTemplate.execute(
                holdReleaseScript,
                List.of(holdKey(seatId), userHoldKey(performanceId, userId)),
                holdValue(performanceId, userId)
        );
        return result == null ? -1L : result;
    }

    /**
     * 큐 이탈·예매 완료 시 hold를 정리. seatId를 Redis에서 역조회해 해제.
     */
    public void releaseByUser(Long performanceId, Long userId) {
        String seatIdStr = redisTemplate.opsForValue().get(userHoldKey(performanceId, userId));
        if (seatIdStr == null) {
            return;
        }
        releaseByKeys(Long.parseLong(seatIdStr), performanceId, userId);
    }

    /**
     * 예매 API 진입 전 hold 보유 여부 검증.
     */
    public void validateHold(Long seatId, Long performanceId, Long userId) {
        String actual = redisTemplate.opsForValue().get(holdKey(seatId));
        if (!holdValue(performanceId, userId).equals(actual)) {
            throw new CustomException(ErrorCode.SEAT_NOT_ON_HOLD);
        }
    }

    /**
     * N개 좌석의 hold 여부를 파이프라인으로 일괄 조회 (N번 왕복 → 1번 왕복).
     * GET으로 값 존재 여부 확인: null=없음, byte[]=있음. EXISTS보다 타입 안전.
     */
    @SuppressWarnings("unchecked")
    public Map<Long, Boolean> isHeldBatch(List<Long> seatIds) {
        if (seatIds.isEmpty()) {
            return Map.of();
        }
        List<Object> results = redisTemplate.executePipelined((RedisCallback<Object>) conn -> {
            for (Long seatId : seatIds) {
                conn.stringCommands().get(holdKey(seatId).getBytes(StandardCharsets.UTF_8));
            }
            return null;
        });

        Map<Long, Boolean> holdMap = new HashMap<>();
        for (int i = 0; i < seatIds.size(); i++) {
            holdMap.put(seatIds.get(i), results.get(i) != null);
        }
        return holdMap;
    }

    // ── key helpers ──────────────────────────────────────────────────────

    String holdKey(Long seatId) {
        return HOLD_KEY_PREFIX + seatId;
    }

    String userHoldKey(Long performanceId, Long userId) {
        return USER_HOLD_KEY_PREFIX + performanceId + ":" + userId;
    }

    private String holdValue(Long performanceId, Long userId) {
        return performanceId + ":" + userId;
    }
}

package com.ticketing.ticketingsystem.seat.service;

import com.ticketing.ticketingsystem.common.exception.CustomException;
import com.ticketing.ticketingsystem.common.exception.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SeatHoldServiceTest {

    // @InjectMocks 미사용: 동일 타입(RedisScript<Long>) 필드 2개 주입 시 순서 오류 방지
    private SeatHoldService seatHoldService;

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private RedisScript<Long> holdAcquireScript;

    @Mock
    private RedisScript<Long> holdReleaseScript;

    @Mock
    private ValueOperations<String, String> valueOps;

    private static final Long PERFORMANCE_ID = 1L;
    private static final Long SEAT_ID        = 10L;
    private static final Long USER_ID        = 5L;

    @BeforeEach
    void setUp() {
        given(redisTemplate.opsForValue()).willReturn(valueOps);
        seatHoldService = new SeatHoldService(redisTemplate, holdAcquireScript, holdReleaseScript);
    }

    // ── key generation ────────────────────────────────────────────────────

    @Test
    @DisplayName("holdKey는 seat:hold:{seatId} 형식으로 생성된다")
    void holdKey_returnsCorrectFormat() {
        assertThat(seatHoldService.holdKey(10L)).isEqualTo("seat:hold:10");
    }

    @Test
    @DisplayName("userHoldKey는 seat:hold:user:{performanceId}:{userId} 형식으로 생성된다")
    void userHoldKey_returnsCorrectFormat() {
        assertThat(seatHoldService.userHoldKey(1L, 5L)).isEqualTo("seat:hold:user:1:5");
    }

    // ── acquire ───────────────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    @Test
    @DisplayName("acquire는 correct keys와 args로 Lua 스크립트를 실행한다")
    void acquire_executesScriptWithCorrectKeysAndArgs() {
        given(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any(), any()))
                .willReturn(1L);

        long result = seatHoldService.acquire(PERFORMANCE_ID, SEAT_ID, USER_ID);

        assertThat(result).isEqualTo(1L);
        verify(redisTemplate).execute(
                eq(holdAcquireScript),
                eq(List.of("seat:hold:10", "seat:hold:user:1:5")),
                eq("1:5"),
                eq("10"),
                eq("300")
        );
    }

    @SuppressWarnings("unchecked")
    @Test
    @DisplayName("acquire가 null을 반환하면 -2로 처리된다")
    void acquire_nullResult_returnsMinus2() {
        given(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any(), any()))
                .willReturn(null);

        long result = seatHoldService.acquire(PERFORMANCE_ID, SEAT_ID, USER_ID);

        assertThat(result).isEqualTo(-2L);
    }

    // ── releaseByKeys ─────────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    @Test
    @DisplayName("releaseByKeys는 correct keys와 args로 release Lua 스크립트를 실행한다")
    void releaseByKeys_executesReleaseScriptWithCorrectArgs() {
        given(redisTemplate.execute(any(RedisScript.class), anyList(), any()))
                .willReturn(1L);

        long result = seatHoldService.releaseByKeys(SEAT_ID, PERFORMANCE_ID, USER_ID);

        assertThat(result).isEqualTo(1L);
        verify(redisTemplate).execute(
                eq(holdReleaseScript),
                eq(List.of("seat:hold:10", "seat:hold:user:1:5")),
                eq("1:5")
        );
    }

    // ── releaseByUser ─────────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    @Test
    @DisplayName("releaseByUser는 userHoldKey에서 seatId를 읽어 release 스크립트를 실행한다")
    void releaseByUser_readsSeatIdAndCallsRelease() {
        given(valueOps.get("seat:hold:user:1:5")).willReturn("10");
        given(redisTemplate.execute(any(RedisScript.class), anyList(), any())).willReturn(1L);

        seatHoldService.releaseByUser(PERFORMANCE_ID, USER_ID);

        verify(valueOps).get("seat:hold:user:1:5");
        verify(redisTemplate).execute(
                eq(holdReleaseScript),
                eq(List.of("seat:hold:10", "seat:hold:user:1:5")),
                eq("1:5")
        );
    }

    @Test
    @DisplayName("releaseByUser는 hold가 없으면 (userHoldKey=null) 아무 작업도 하지 않는다")
    void releaseByUser_noHold_doesNothing() {
        given(valueOps.get("seat:hold:user:1:5")).willReturn(null);

        seatHoldService.releaseByUser(PERFORMANCE_ID, USER_ID);

        // execute()가 호출되지 않아야 한다 — no interaction
    }

    // ── validateHold ──────────────────────────────────────────────────────

    @Test
    @DisplayName("holdKey 값이 {performanceId}:{userId}와 일치하면 예외 없이 통과한다")
    void validateHold_matchingValue_passes() {
        given(valueOps.get("seat:hold:10")).willReturn("1:5");

        seatHoldService.validateHold(SEAT_ID, PERFORMANCE_ID, USER_ID);

        // 예외 없음
    }

    @Test
    @DisplayName("holdKey가 없거나 값이 다르면 SEAT_NOT_ON_HOLD 예외가 발생한다")
    void validateHold_mismatch_throwsSeatNotOnHold() {
        given(valueOps.get("seat:hold:10")).willReturn(null);

        assertThatThrownBy(() -> seatHoldService.validateHold(SEAT_ID, PERFORMANCE_ID, USER_ID))
                .isInstanceOf(CustomException.class)
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(ErrorCode.SEAT_NOT_ON_HOLD));
    }

    @Test
    @DisplayName("holdKey 값이 다른 사용자이면 SEAT_NOT_ON_HOLD 예외가 발생한다")
    void validateHold_differentUser_throwsSeatNotOnHold() {
        given(valueOps.get("seat:hold:10")).willReturn("1:99"); // userId=99, not 5

        assertThatThrownBy(() -> seatHoldService.validateHold(SEAT_ID, PERFORMANCE_ID, USER_ID))
                .isInstanceOf(CustomException.class)
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(ErrorCode.SEAT_NOT_ON_HOLD));
    }
}

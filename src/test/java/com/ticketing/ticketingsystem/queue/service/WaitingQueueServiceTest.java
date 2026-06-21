package com.ticketing.ticketingsystem.queue.service;

import com.ticketing.ticketingsystem.common.exception.CustomException;
import com.ticketing.ticketingsystem.common.exception.ErrorCode;
import com.ticketing.ticketingsystem.queue.dto.response.QueueStatusResponse;
import com.ticketing.ticketingsystem.seat.service.SeatHoldService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WaitingQueueServiceTest {

    @InjectMocks
    private WaitingQueueService waitingQueueService;

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private SeatHoldService seatHoldService;

    @Mock
    private ZSetOperations<String, String> zSetOps;

    @Mock
    private ValueOperations<String, String> valueOps;

    private static final Long PERFORMANCE_ID = 1L;
    private static final Long USER_ID        = 10L;
    private static final int  MAX_ACTIVE     = 3;

    private static final String QUEUE_KEY = "queue:1";
    private static final String PASS_KEY  = "queue:pass:1:10";

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(waitingQueueService, "maxActiveUsers", MAX_ACTIVE);
        given(redisTemplate.opsForZSet()).willReturn(zSetOps);
        given(redisTemplate.opsForValue()).willReturn(valueOps);
    }

    // ─── enter ───────────────────────────────────────────────────────────

    @Test
    @DisplayName("첫 진입 시 ZSet에 추가되고 rank < MAX이면 pass token이 발급된다")
    void enter_firstTime_addsToZSetAndIssuesPassToken() {
        given(zSetOps.addIfAbsent(eq(QUEUE_KEY), eq("10"), anyDouble())).willReturn(true);
        given(zSetOps.rank(QUEUE_KEY, "10")).willReturn(0L);

        QueueStatusResponse result = waitingQueueService.enter(PERFORMANCE_ID, USER_ID);

        verify(zSetOps).addIfAbsent(eq(QUEUE_KEY), eq("10"), anyDouble());
        verify(valueOps).set(eq(PASS_KEY), eq("1"), any(Duration.class));
        assertThat(result.isActive()).isTrue();
        assertThat(result.getPosition()).isEqualTo(1L);
        assertThat(result.getEstimatedWaitSeconds()).isNull();
    }

    @Test
    @DisplayName("이미 큐에 있을 때 중복 호출하면 NX로 기존 순서가 유지된다")
    void enter_alreadyInQueue_keepOriginalPositionViaNx() {
        given(zSetOps.addIfAbsent(eq(QUEUE_KEY), eq("10"), anyDouble())).willReturn(false);
        given(zSetOps.rank(QUEUE_KEY, "10")).willReturn(1L);

        QueueStatusResponse result = waitingQueueService.enter(PERFORMANCE_ID, USER_ID);

        verify(zSetOps).addIfAbsent(eq(QUEUE_KEY), eq("10"), anyDouble());
        assertThat(result.getRank()).isEqualTo(1L);
        assertThat(result.isActive()).isTrue();
    }

    @Test
    @DisplayName("rank >= MAX이면 active=false이고 pass token이 발급되지 않는다")
    void enter_rankAboveMax_returnsWaitingWithoutPassToken() {
        given(zSetOps.addIfAbsent(eq(QUEUE_KEY), eq("10"), anyDouble())).willReturn(true);
        given(zSetOps.rank(QUEUE_KEY, "10")).willReturn(5L);  // rank 5 >= MAX(3)

        QueueStatusResponse result = waitingQueueService.enter(PERFORMANCE_ID, USER_ID);

        verify(valueOps, never()).set(anyString(), anyString(), any(Duration.class));
        assertThat(result.isActive()).isFalse();
        assertThat(result.getEstimatedWaitSeconds()).isPositive();
    }

    // ─── getStatus ───────────────────────────────────────────────────────

    @Test
    @DisplayName("큐에 없는 사용자는 notInQueue 응답을 받는다")
    void getStatus_notInQueue_returnsNotInQueue() {
        given(zSetOps.rank(QUEUE_KEY, "10")).willReturn(null);

        QueueStatusResponse result = waitingQueueService.getStatus(PERFORMANCE_ID, USER_ID);

        assertThat(result.isActive()).isFalse();
        assertThat(result.getRank()).isNull();
        assertThat(result.getPosition()).isNull();
    }

    @Test
    @DisplayName("rank < MAX이면 pass token을 발급(또는 TTL 갱신)하고 active=true를 반환한다")
    void getStatus_rankBelowMax_issuesPassToken() {
        given(zSetOps.rank(QUEUE_KEY, "10")).willReturn(2L);  // rank 2 < MAX(3)

        waitingQueueService.getStatus(PERFORMANCE_ID, USER_ID);

        verify(valueOps).set(eq(PASS_KEY), eq("1"), any(Duration.class));
    }

    // ─── remove ──────────────────────────────────────────────────────────

    @Test
    @DisplayName("remove 호출 시 ZSet entry와 pass token 키가 모두 삭제된다")
    void remove_deletesZSetEntryAndPassToken() {
        waitingQueueService.remove(PERFORMANCE_ID, USER_ID);

        verify(zSetOps).remove(QUEUE_KEY, "10");
        verify(redisTemplate).delete(PASS_KEY);
    }

    // ─── validatePassToken ───────────────────────────────────────────────

    @Test
    @DisplayName("pass token이 없으면 QUEUE_ENTRY_REQUIRED 예외가 발생한다")
    void validatePassToken_noPassToken_throwsQueueEntryRequired() {
        given(redisTemplate.hasKey(PASS_KEY)).willReturn(false);

        assertThatThrownBy(() -> waitingQueueService.validatePassToken(PERFORMANCE_ID, USER_ID))
                .isInstanceOf(CustomException.class)
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(ErrorCode.QUEUE_ENTRY_REQUIRED));
    }

    @Test
    @DisplayName("pass token이 있으면 예외 없이 통과한다")
    void validatePassToken_hasPassToken_passes() {
        given(redisTemplate.hasKey(PASS_KEY)).willReturn(true);

        waitingQueueService.validatePassToken(PERFORMANCE_ID, USER_ID);

        // 예외 없음
    }
}

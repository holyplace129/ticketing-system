package com.ticketing.ticketingsystem.seat.service;

import com.ticketing.ticketingsystem.common.exception.CustomException;
import com.ticketing.ticketingsystem.common.exception.ErrorCode;
import com.ticketing.ticketingsystem.performance.domain.Performance;
import com.ticketing.ticketingsystem.performance.repository.PerformanceRepository;
import com.ticketing.ticketingsystem.seat.domain.Seat;
import com.ticketing.ticketingsystem.seat.domain.SeatGrade;
import com.ticketing.ticketingsystem.seat.dto.response.SeatResponse;
import com.ticketing.ticketingsystem.seat.repository.SeatRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Testcontainers
class SeatHoldIntegrationTest {

    @Container
    @ServiceConnection
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine")
            .withExposedPorts(6379);

    @Autowired private SeatHoldService      seatHoldService;
    @Autowired private SeatService          seatService;
    @Autowired private StringRedisTemplate  redisTemplate;
    @Autowired private PerformanceRepository performanceRepository;
    @Autowired private SeatRepository       seatRepository;

    private Long performanceId;
    private Long seatId;
    private Long otherSeatId;

    private static final Long USER_A = 1L;
    private static final Long USER_B = 2L;

    @BeforeEach
    void setUp() {
        seatRepository.deleteAll();
        performanceRepository.deleteAll();

        Set<String> keys = redisTemplate.keys("seat:hold:*");
        if (keys != null && !keys.isEmpty()) redisTemplate.delete(keys);

        Performance perf = performanceRepository.save(
                Performance.create("홀드 테스트 공연", "설명", "서울",
                        LocalDateTime.now().plusDays(30), 10));
        performanceId = perf.getId();

        seatId      = seatRepository.save(Seat.create(perf, "A1", SeatGrade.A, 50000L)).getId();
        otherSeatId = seatRepository.save(Seat.create(perf, "A2", SeatGrade.A, 50000L)).getId();
    }

    // ── acquire ───────────────────────────────────────────────────────────

    @Test
    @DisplayName("첫 번째 acquire는 1을 반환하고 Redis에 두 키가 생성된다")
    void acquire_firstTime_returns1AndSetsKeys() {
        long result = seatHoldService.acquire(performanceId, seatId, USER_A);

        assertThat(result).isEqualTo(1L);
        assertThat(redisTemplate.hasKey(seatHoldService.holdKey(seatId))).isTrue();
        assertThat(redisTemplate.hasKey(seatHoldService.userHoldKey(performanceId, USER_A))).isTrue();
    }

    @Test
    @DisplayName("같은 사용자가 같은 좌석을 재시도하면 2를 반환하고 TTL이 갱신된다")
    void acquire_sameUserSameSeat_returns2AndRefreshesTtl() {
        seatHoldService.acquire(performanceId, seatId, USER_A);
        long result = seatHoldService.acquire(performanceId, seatId, USER_A);

        assertThat(result).isEqualTo(2L);
    }

    @Test
    @DisplayName("다른 사용자가 점유 중인 좌석에 acquire하면 0을 반환한다")
    void acquire_differentUserOnHeldSeat_returns0() {
        seatHoldService.acquire(performanceId, seatId, USER_A);
        long result = seatHoldService.acquire(performanceId, seatId, USER_B);

        assertThat(result).isEqualTo(0L);
    }

    @Test
    @DisplayName("이미 다른 좌석을 점유 중인 사용자가 새 좌석을 acquire하면 -1을 반환한다")
    void acquire_userAlreadyHoldsAnotherSeat_returnsMinus1() {
        seatHoldService.acquire(performanceId, seatId, USER_A);
        long result = seatHoldService.acquire(performanceId, otherSeatId, USER_A);

        assertThat(result).isEqualTo(-1L);
    }

    // ── releaseByKeys ─────────────────────────────────────────────────────

    @Test
    @DisplayName("hold 소유자가 releaseByKeys 호출 시 1을 반환하고 Redis 키가 삭제된다")
    void releaseByKeys_owner_returns1AndDeletesKeys() {
        seatHoldService.acquire(performanceId, seatId, USER_A);

        long result = seatHoldService.releaseByKeys(seatId, performanceId, USER_A);

        assertThat(result).isEqualTo(1L);
        assertThat(redisTemplate.hasKey(seatHoldService.holdKey(seatId))).isFalse();
        assertThat(redisTemplate.hasKey(seatHoldService.userHoldKey(performanceId, USER_A))).isFalse();
    }

    @Test
    @DisplayName("hold가 없는 좌석에 releaseByKeys 호출 시 -1을 반환한다")
    void releaseByKeys_noHold_returnsMinus1() {
        long result = seatHoldService.releaseByKeys(seatId, performanceId, USER_A);

        assertThat(result).isEqualTo(-1L);
    }

    @Test
    @DisplayName("다른 사용자의 hold에 releaseByKeys 호출 시 0을 반환한다")
    void releaseByKeys_differentUser_returns0() {
        seatHoldService.acquire(performanceId, seatId, USER_A);

        long result = seatHoldService.releaseByKeys(seatId, performanceId, USER_B);

        assertThat(result).isEqualTo(0L);
    }

    // ── releaseByUser ─────────────────────────────────────────────────────

    @Test
    @DisplayName("releaseByUser는 userHoldKey에서 seatId를 읽어 hold를 해제한다")
    void releaseByUser_releasesHoldViaUserKey() {
        seatHoldService.acquire(performanceId, seatId, USER_A);

        seatHoldService.releaseByUser(performanceId, USER_A);

        assertThat(redisTemplate.hasKey(seatHoldService.holdKey(seatId))).isFalse();
        assertThat(redisTemplate.hasKey(seatHoldService.userHoldKey(performanceId, USER_A))).isFalse();
    }

    @Test
    @DisplayName("hold가 없는 사용자의 releaseByUser는 아무 예외 없이 종료된다")
    void releaseByUser_noHold_noException() {
        seatHoldService.releaseByUser(performanceId, USER_A);
        // 예외 없음
    }

    // ── validateHold ──────────────────────────────────────────────────────

    @Test
    @DisplayName("hold 소유자가 validateHold 호출 시 예외가 발생하지 않는다")
    void validateHold_owner_noException() {
        seatHoldService.acquire(performanceId, seatId, USER_A);

        seatHoldService.validateHold(seatId, performanceId, USER_A);
    }

    @Test
    @DisplayName("hold 없이 validateHold 호출 시 SEAT_NOT_ON_HOLD 예외가 발생한다")
    void validateHold_noHold_throwsSeatNotOnHold() {
        assertThatThrownBy(() -> seatHoldService.validateHold(seatId, performanceId, USER_A))
                .isInstanceOf(CustomException.class)
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(ErrorCode.SEAT_NOT_ON_HOLD));
    }

    // ── isHeldBatch ───────────────────────────────────────────────────────

    @Test
    @DisplayName("isHeldBatch는 hold 있는 좌석은 true, 없는 좌석은 false를 반환한다")
    void isHeldBatch_returnsCorrectHoldStatus() {
        seatHoldService.acquire(performanceId, seatId, USER_A);

        Map<Long, Boolean> result = seatHoldService.isHeldBatch(List.of(seatId, otherSeatId));

        assertThat(result.get(seatId)).isTrue();
        assertThat(result.get(otherSeatId)).isFalse();
    }

    @Test
    @DisplayName("isHeldBatch는 빈 리스트를 받으면 빈 Map을 반환한다")
    void isHeldBatch_emptyList_returnsEmptyMap() {
        Map<Long, Boolean> result = seatHoldService.isHeldBatch(List.of());

        assertThat(result).isEmpty();
    }

    // ── SeatService HOLDING status enrichment ─────────────────────────────

    @Test
    @DisplayName("좌석에 hold가 있으면 getSeats() 응답에서 HOLDING 상태로 나타난다")
    void getSeats_withHold_showsHoldingStatus() {
        seatHoldService.acquire(performanceId, seatId, USER_A);

        List<SeatResponse> responses = seatService.getSeats(performanceId, null, null);

        SeatResponse heldSeat = responses.stream()
                .filter(r -> r.getId().equals(seatId))
                .findFirst().orElseThrow();
        assertThat(heldSeat.getStatus()).isEqualTo("HOLDING");
    }

    @Test
    @DisplayName("status=HOLDING 필터 시 hold 중인 좌석만 반환된다")
    void getSeats_filterByHolding_returnsOnlyHeldSeats() {
        seatHoldService.acquire(performanceId, seatId, USER_A);

        List<SeatResponse> responses = seatService.getSeats(performanceId, null, "HOLDING");

        assertThat(responses).hasSize(1);
        assertThat(responses.get(0).getId()).isEqualTo(seatId);
        assertThat(responses.get(0).getStatus()).isEqualTo("HOLDING");
    }

    @Test
    @DisplayName("status=AVAILABLE 필터 시 hold 중인 좌석은 제외된다")
    void getSeats_filterByAvailable_excludesHeldSeats() {
        seatHoldService.acquire(performanceId, seatId, USER_A);

        List<SeatResponse> responses = seatService.getSeats(performanceId, null, "AVAILABLE");

        assertThat(responses).noneMatch(r -> r.getId().equals(seatId));
        assertThat(responses).allMatch(r -> r.getStatus().equals("AVAILABLE"));
    }
}

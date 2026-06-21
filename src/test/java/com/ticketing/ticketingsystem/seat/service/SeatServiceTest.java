package com.ticketing.ticketingsystem.seat.service;

import com.ticketing.ticketingsystem.common.exception.CustomException;
import com.ticketing.ticketingsystem.common.exception.ErrorCode;
import com.ticketing.ticketingsystem.performance.domain.Performance;
import com.ticketing.ticketingsystem.performance.repository.PerformanceRepository;
import com.ticketing.ticketingsystem.seat.domain.Seat;
import com.ticketing.ticketingsystem.seat.domain.SeatGrade;
import com.ticketing.ticketingsystem.seat.domain.SeatStatus;
import com.ticketing.ticketingsystem.seat.dto.response.SeatResponse;
import com.ticketing.ticketingsystem.seat.repository.SeatRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SeatServiceTest {

    @InjectMocks
    private SeatService seatService;

    @Mock
    private SeatRepository seatRepository;

    @Mock
    private PerformanceRepository performanceRepository;

    @Mock
    private SeatHoldService seatHoldService;

    private Performance performance;
    private Seat seatA;
    private Seat seatB;

    @BeforeEach
    void setUp() {
        performance = Performance.create(
                "테스트 공연", "설명", "서울",
                LocalDateTime.now().plusDays(30), 100
        );
        seatA = Seat.create(performance, "A1", SeatGrade.A, 50000L);
        seatB = Seat.create(performance, "B1", SeatGrade.S, 30000L);
        // SeatHoldService는 pipelining으로 hold 확인. HashMap 사용 (Map.of()는 null key 불허)
        given(seatHoldService.isHeldBatch(any())).willReturn(new HashMap<>());
    }

    @Test
    @DisplayName("존재하지 않는 공연 ID로 좌석 조회 시 PERFORMANCE_NOT_FOUND 예외가 발생한다")
    void getSeats_performanceNotFound_throwsException() {
        given(performanceRepository.existsById(999L)).willReturn(false);

        assertThatThrownBy(() -> seatService.getSeats(999L, null, null))
                .isInstanceOf(CustomException.class)
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(ErrorCode.PERFORMANCE_NOT_FOUND));
    }

    @Test
    @DisplayName("grade·status 필터 없이 조회하면 공연의 전체 좌석을 반환한다")
    void getSeats_noFilter_returnsAllSeats() {
        given(performanceRepository.existsById(1L)).willReturn(true);
        given(seatRepository.findByPerformanceId(1L)).willReturn(List.of(seatA, seatB));

        List<SeatResponse> result = seatService.getSeats(1L, null, null);

        assertThat(result).hasSize(2);
        verify(seatRepository).findByPerformanceId(1L);
    }

    @Test
    @DisplayName("grade 필터만 적용하면 해당 등급의 좌석만 반환한다")
    void getSeats_gradeFilterOnly_returnsSeatsByGrade() {
        given(performanceRepository.existsById(1L)).willReturn(true);
        given(seatRepository.findByPerformanceIdAndGrade(1L, SeatGrade.A)).willReturn(List.of(seatA));

        List<SeatResponse> result = seatService.getSeats(1L, SeatGrade.A, null);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getGrade()).isEqualTo(SeatGrade.A.name());
        verify(seatRepository).findByPerformanceIdAndGrade(1L, SeatGrade.A);
    }

    @Test
    @DisplayName("status=AVAILABLE 필터는 DB에서 AVAILABLE 좌석을 조회한다")
    void getSeats_statusFilterAvailable_queriesDbWithAvailableStatus() {
        given(performanceRepository.existsById(1L)).willReturn(true);
        given(seatRepository.findByPerformanceIdAndStatus(1L, SeatStatus.AVAILABLE))
                .willReturn(List.of(seatA, seatB));

        List<SeatResponse> result = seatService.getSeats(1L, null, "AVAILABLE");

        assertThat(result).hasSize(2);
        verify(seatRepository).findByPerformanceIdAndStatus(1L, SeatStatus.AVAILABLE);
    }

    @Test
    @DisplayName("grade·status 모두 적용하면 두 조건을 동시에 만족하는 좌석만 반환한다")
    void getSeats_bothFilters_returnsSeatsByGradeAndStatus() {
        given(performanceRepository.existsById(1L)).willReturn(true);
        given(seatRepository.findByPerformanceIdAndGradeAndStatus(1L, SeatGrade.A, SeatStatus.AVAILABLE))
                .willReturn(List.of(seatA));

        List<SeatResponse> result = seatService.getSeats(1L, SeatGrade.A, "AVAILABLE");

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getSeatNumber()).isEqualTo("A1");
        verify(seatRepository).findByPerformanceIdAndGradeAndStatus(1L, SeatGrade.A, SeatStatus.AVAILABLE);
    }

    @Test
    @DisplayName("status=HOLDING 필터는 DB에서 AVAILABLE로 조회 후 Redis 보강 결과를 필터링한다")
    void getSeats_statusFilterHolding_queriesAvailableFromDb() {
        given(performanceRepository.existsById(1L)).willReturn(true);
        given(seatRepository.findByPerformanceIdAndStatus(1L, SeatStatus.AVAILABLE))
                .willReturn(List.of(seatA));

        // hold 없음 → AVAILABLE 반환 → HOLDING 필터에 걸려 0건
        List<SeatResponse> result = seatService.getSeats(1L, null, "HOLDING");

        assertThat(result).isEmpty();
        verify(seatRepository).findByPerformanceIdAndStatus(1L, SeatStatus.AVAILABLE);
    }

    @Test
    @DisplayName("조건에 맞는 좌석이 없으면 빈 리스트를 반환한다")
    void getSeats_noMatchingSeats_returnsEmptyList() {
        given(performanceRepository.existsById(1L)).willReturn(true);
        given(seatRepository.findByPerformanceIdAndGrade(1L, SeatGrade.S)).willReturn(List.of());

        List<SeatResponse> result = seatService.getSeats(1L, SeatGrade.S, null);

        assertThat(result).isEmpty();
    }
}

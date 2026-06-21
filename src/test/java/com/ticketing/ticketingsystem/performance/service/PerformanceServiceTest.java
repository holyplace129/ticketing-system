package com.ticketing.ticketingsystem.performance.service;

import com.ticketing.ticketingsystem.common.exception.CustomException;
import com.ticketing.ticketingsystem.common.exception.ErrorCode;
import com.ticketing.ticketingsystem.common.response.PageResponse;
import com.ticketing.ticketingsystem.performance.domain.Performance;
import com.ticketing.ticketingsystem.performance.domain.PerformanceStatus;
import com.ticketing.ticketingsystem.performance.dto.request.CreatePerformanceRequest;
import com.ticketing.ticketingsystem.performance.dto.request.SeatRequest;
import com.ticketing.ticketingsystem.performance.dto.request.UpdatePerformanceRequest;
import com.ticketing.ticketingsystem.performance.dto.response.PerformanceSummaryResponse;
import com.ticketing.ticketingsystem.performance.repository.PerformanceRepository;
import com.ticketing.ticketingsystem.seat.domain.SeatGrade;
import com.ticketing.ticketingsystem.seat.repository.SeatRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class PerformanceServiceTest {

    @InjectMocks
    private PerformanceService performanceService;

    @Mock
    private PerformanceRepository performanceRepository;

    @Mock
    private SeatRepository seatRepository;

    private Performance buildPerformance(Long id) {
        Performance p = Performance.create(
                "BTS 월드투어", "공연 설명", "잠실 올림픽 경기장",
                LocalDateTime.of(2027, 6, 1, 18, 0), 2
        );
        ReflectionTestUtils.setField(p, "id", id);
        return p;
    }

    private CreatePerformanceRequest buildCreateRequest() {
        CreatePerformanceRequest req = new CreatePerformanceRequest();
        SeatRequest s1 = new SeatRequest();
        ReflectionTestUtils.setField(s1, "seatNumber", "A1");
        ReflectionTestUtils.setField(s1, "grade", SeatGrade.A);
        ReflectionTestUtils.setField(s1, "price", 50000L);
        ReflectionTestUtils.setField(req, "name", "BTS 월드투어");
        ReflectionTestUtils.setField(req, "description", "공연 설명");
        ReflectionTestUtils.setField(req, "venue", "잠실 올림픽 경기장");
        ReflectionTestUtils.setField(req, "performDate", LocalDateTime.of(2027, 6, 1, 18, 0));
        ReflectionTestUtils.setField(req, "seats", List.of(s1));
        return req;
    }

    @Test
    @DisplayName("공연 등록 시 공연과 좌석이 저장된다")
    void create_savesPerformanceAndSeats() {
        Performance saved = buildPerformance(1L);
        given(performanceRepository.save(any(Performance.class))).willReturn(saved);

        performanceService.create(buildCreateRequest());

        verify(performanceRepository).save(any(Performance.class));
        verify(seatRepository).saveAll(any());
    }

    @Test
    @DisplayName("공연 목록 조회는 페이지 정보와 함께 반환된다")
    void getList_returnsPagedResult() {
        Performance p = buildPerformance(1L);
        Pageable pageable = PageRequest.of(0, 20);
        given(performanceRepository.findAll(pageable))
                .willReturn(new PageImpl<>(List.of(p), pageable, 1));

        PageResponse<PerformanceSummaryResponse> result = performanceService.getList(pageable);

        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getTotalElements()).isEqualTo(1);
        assertThat(result.getCurrentPage()).isEqualTo(0);
    }

    @Test
    @DisplayName("존재하지 않는 공연 단건 조회 시 PERFORMANCE_NOT_FOUND 예외가 발생한다")
    void getOne_notFound_throwsException() {
        given(performanceRepository.findById(999L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> performanceService.getOne(999L))
                .isInstanceOf(CustomException.class)
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(ErrorCode.PERFORMANCE_NOT_FOUND));
    }

    @Test
    @DisplayName("공연 수정 성공 시 이름과 장소가 변경된다")
    void update_success_fieldsAreUpdated() {
        Performance p = buildPerformance(1L);
        given(performanceRepository.findById(1L)).willReturn(Optional.of(p));

        UpdatePerformanceRequest req = new UpdatePerformanceRequest();
        ReflectionTestUtils.setField(req, "name", "새 공연명");
        ReflectionTestUtils.setField(req, "description", "새 설명");
        ReflectionTestUtils.setField(req, "venue", "KSPO DOME");
        ReflectionTestUtils.setField(req, "performDate", LocalDateTime.of(2027, 8, 1, 18, 0));

        performanceService.update(1L, req);

        assertThat(p.getName()).isEqualTo("새 공연명");
        assertThat(p.getVenue()).isEqualTo("KSPO DOME");
    }

    @Test
    @DisplayName("ENDED 상태인 공연은 수정할 수 없다")
    void update_endedPerformance_throwsException() {
        Performance ended = buildPerformance(1L);
        ended.end();
        given(performanceRepository.findById(1L)).willReturn(Optional.of(ended));

        UpdatePerformanceRequest req = new UpdatePerformanceRequest();
        ReflectionTestUtils.setField(req, "name", "새 이름");
        ReflectionTestUtils.setField(req, "description", "새 설명");
        ReflectionTestUtils.setField(req, "venue", "새 장소");
        ReflectionTestUtils.setField(req, "performDate", LocalDateTime.now().plusDays(60));

        assertThatThrownBy(() -> performanceService.update(1L, req))
                .isInstanceOf(CustomException.class)
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(ErrorCode.PERFORMANCE_ALREADY_ENDED));
    }

    @Test
    @DisplayName("공연 삭제(종료 처리) 시 상태가 ENDED로 변경된다")
    void delete_changesStatusToEnded() {
        Performance p = buildPerformance(1L);
        given(performanceRepository.findById(1L)).willReturn(Optional.of(p));

        performanceService.delete(1L);

        assertThat(p.getStatus()).isEqualTo(PerformanceStatus.ENDED);
    }
}

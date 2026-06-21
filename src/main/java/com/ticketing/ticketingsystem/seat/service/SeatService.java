package com.ticketing.ticketingsystem.seat.service;

import com.ticketing.ticketingsystem.common.exception.CustomException;
import com.ticketing.ticketingsystem.common.exception.ErrorCode;
import com.ticketing.ticketingsystem.performance.repository.PerformanceRepository;
import com.ticketing.ticketingsystem.seat.domain.Seat;
import com.ticketing.ticketingsystem.seat.domain.SeatGrade;
import com.ticketing.ticketingsystem.seat.domain.SeatStatus;
import com.ticketing.ticketingsystem.seat.dto.response.SeatResponse;
import com.ticketing.ticketingsystem.seat.repository.SeatRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class SeatService {

    private final SeatRepository      seatRepository;
    private final PerformanceRepository performanceRepository;
    private final SeatHoldService     seatHoldService;

    @Transactional(readOnly = true)
    public List<SeatResponse> getSeats(Long performanceId, SeatGrade grade, String statusFilter) {
        if (!performanceRepository.existsById(performanceId)) {
            throw new CustomException(ErrorCode.PERFORMANCE_NOT_FOUND);
        }

        // HOLDING은 DB에 없는 가상 상태 — DB 조회는 AVAILABLE로 변환
        SeatStatus dbStatus = toDbStatus(statusFilter);

        List<Seat> seats;
        if (grade != null && dbStatus != null) {
            seats = seatRepository.findByPerformanceIdAndGradeAndStatus(performanceId, grade, dbStatus);
        } else if (grade != null) {
            seats = seatRepository.findByPerformanceIdAndGrade(performanceId, grade);
        } else if (dbStatus != null) {
            seats = seatRepository.findByPerformanceIdAndStatus(performanceId, dbStatus);
        } else {
            seats = seatRepository.findByPerformanceId(performanceId);
        }

        // AVAILABLE 좌석 ID만 수집 → Redis pipelining으로 hold 일괄 확인
        List<Long> availableSeatIds = seats.stream()
                .filter(s -> s.getStatus() == SeatStatus.AVAILABLE)
                .map(Seat::getId)
                .toList();
        Map<Long, Boolean> holdMap = seatHoldService.isHeldBatch(availableSeatIds);

        List<SeatResponse> responses = seats.stream()
                .map(seat -> SeatResponse.from(seat, Boolean.TRUE.equals(holdMap.get(seat.getId()))))
                .toList();

        // HOLDING vs AVAILABLE은 DB 필터 후 Redis 정보로 재분류
        if (statusFilter != null) {
            responses = responses.stream()
                    .filter(r -> statusFilter.equalsIgnoreCase(r.getStatus()))
                    .toList();
        }

        return responses;
    }

    @Transactional(readOnly = true)
    public Seat findSeatWithPerformance(Long seatId) {
        return seatRepository.findByIdWithPerformance(seatId)
                .orElseThrow(() -> new CustomException(ErrorCode.SEAT_NOT_FOUND));
    }

    private SeatStatus toDbStatus(String statusFilter) {
        if (statusFilter == null) return null;
        return switch (statusFilter.toUpperCase()) {
            case "RESERVED"            -> SeatStatus.RESERVED;
            case "AVAILABLE", "HOLDING" -> SeatStatus.AVAILABLE;
            default                     -> null;
        };
    }
}

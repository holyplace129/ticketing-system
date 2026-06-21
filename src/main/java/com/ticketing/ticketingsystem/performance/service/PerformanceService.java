package com.ticketing.ticketingsystem.performance.service;

import com.ticketing.ticketingsystem.common.exception.CustomException;
import com.ticketing.ticketingsystem.common.exception.ErrorCode;
import com.ticketing.ticketingsystem.common.response.PageResponse;
import com.ticketing.ticketingsystem.performance.domain.Performance;
import com.ticketing.ticketingsystem.performance.domain.PerformanceStatus;
import com.ticketing.ticketingsystem.performance.dto.request.CreatePerformanceRequest;
import com.ticketing.ticketingsystem.performance.dto.request.UpdatePerformanceRequest;
import com.ticketing.ticketingsystem.performance.dto.response.PerformanceResponse;
import com.ticketing.ticketingsystem.performance.dto.response.PerformanceSummaryResponse;
import com.ticketing.ticketingsystem.performance.repository.PerformanceRepository;
import com.ticketing.ticketingsystem.seat.domain.Seat;
import com.ticketing.ticketingsystem.seat.repository.SeatRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class PerformanceService {

    private final PerformanceRepository performanceRepository;
    private final SeatRepository seatRepository;

    @CacheEvict(value = "performances", allEntries = true)
    @Transactional
    public PerformanceResponse create(CreatePerformanceRequest request) {
        Performance performance = Performance.create(
                request.getName(),
                request.getDescription(),
                request.getVenue(),
                request.getPerformDate(),
                request.getSeats().size()
        );
        Performance saved = performanceRepository.save(performance);

        List<Seat> seats = request.getSeats().stream()
                .map(s -> Seat.create(saved, s.getSeatNumber(), s.getGrade(), s.getPrice()))
                .toList();
        seatRepository.saveAll(seats);

        return PerformanceResponse.from(saved);
    }

    @Cacheable(value = "performances", key = "'page:' + #pageable.pageNumber + ':size:' + #pageable.pageSize")
    @Transactional(readOnly = true)
    public PageResponse<PerformanceSummaryResponse> getList(Pageable pageable) {
        return PageResponse.from(
                performanceRepository.findAll(pageable).map(PerformanceSummaryResponse::from)
        );
    }

    @Transactional(readOnly = true)
    public PerformanceResponse getOne(Long id) {
        return PerformanceResponse.from(findPerformance(id));
    }

    @CacheEvict(value = "performances", allEntries = true)
    @Transactional
    public PerformanceResponse update(Long id, UpdatePerformanceRequest request) {
        Performance performance = findPerformance(id);
        if (performance.getStatus() == PerformanceStatus.ENDED) {
            throw new CustomException(ErrorCode.PERFORMANCE_ALREADY_ENDED);
        }
        performance.update(request.getName(), request.getDescription(),
                request.getVenue(), request.getPerformDate());
        return PerformanceResponse.from(performance);
    }

    @CacheEvict(value = "performances", allEntries = true)
    @Transactional
    public void delete(Long id) {
        findPerformance(id).end();
    }

    private Performance findPerformance(Long id) {
        return performanceRepository.findById(id)
                .orElseThrow(() -> new CustomException(ErrorCode.PERFORMANCE_NOT_FOUND));
    }
}

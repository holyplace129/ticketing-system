package com.ticketing.ticketingsystem.seat.repository;

import com.ticketing.ticketingsystem.seat.domain.Seat;
import com.ticketing.ticketingsystem.seat.domain.SeatGrade;
import com.ticketing.ticketingsystem.seat.domain.SeatStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface SeatRepository extends JpaRepository<Seat, Long> {

    List<Seat> findByPerformanceId(Long performanceId);

    List<Seat> findByPerformanceIdAndGrade(Long performanceId, SeatGrade grade);

    List<Seat> findByPerformanceIdAndStatus(Long performanceId, SeatStatus status);

    List<Seat> findByPerformanceIdAndGradeAndStatus(Long performanceId, SeatGrade grade, SeatStatus status);

    long countByPerformanceIdAndStatus(Long performanceId, SeatStatus status);

    @Query("SELECT s FROM Seat s JOIN FETCH s.performance WHERE s.id = :id")
    Optional<Seat> findByIdWithPerformance(@Param("id") Long id);
}

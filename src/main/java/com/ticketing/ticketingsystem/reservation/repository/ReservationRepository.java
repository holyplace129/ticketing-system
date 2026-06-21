package com.ticketing.ticketingsystem.reservation.repository;

import com.ticketing.ticketingsystem.reservation.domain.Reservation;
import com.ticketing.ticketingsystem.reservation.domain.ReservationStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface ReservationRepository extends JpaRepository<Reservation, Long> {

    @Query("SELECT r FROM Reservation r JOIN FETCH r.user JOIN FETCH r.seat s JOIN FETCH s.performance WHERE r.id = :id")
    Optional<Reservation> findByIdWithDetails(@Param("id") Long id);

    @Query("SELECT r FROM Reservation r JOIN FETCH r.user JOIN FETCH r.seat s JOIN FETCH s.performance WHERE r.user.id = :userId ORDER BY r.reservedAt DESC")
    List<Reservation> findByUserIdWithDetails(@Param("userId") Long userId);

    long countBySeatIdAndStatus(Long seatId, ReservationStatus status);

    @Query("SELECT r.id FROM Reservation r WHERE r.status = 'PENDING' AND r.reservedAt < :threshold")
    List<Long> findExpiredPendingIds(@Param("threshold") LocalDateTime threshold);
}

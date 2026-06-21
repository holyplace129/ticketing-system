package com.ticketing.ticketingsystem.payment.repository;

import com.ticketing.ticketingsystem.payment.domain.Payment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface PaymentRepository extends JpaRepository<Payment, Long> {

    @Query("""
            SELECT p FROM Payment p
            JOIN FETCH p.reservation r
            JOIN FETCH r.seat s
            JOIN FETCH s.performance
            WHERE p.id = :id
            """)
    Optional<Payment> findByIdWithReservation(@Param("id") Long id);

    Optional<Payment> findByReservationId(Long reservationId);
}

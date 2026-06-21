package com.ticketing.ticketingsystem.reservation.dto.response;

import com.ticketing.ticketingsystem.reservation.domain.Reservation;
import com.ticketing.ticketingsystem.seat.domain.Seat;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
@AllArgsConstructor
public class ReservationResponse {

    private Long id;
    private Long userId;
    private String userNickname;
    private Long seatId;
    private String seatNumber;
    private String performanceName;
    private LocalDateTime performDate;
    private String grade;
    private long price;
    private String status;
    private LocalDateTime reservedAt;
    private LocalDateTime cancelledAt;

    public static ReservationResponse from(Reservation reservation) {
        Seat seat = reservation.getSeat();
        return new ReservationResponse(
                reservation.getId(),
                reservation.getUser().getId(),
                reservation.getUser().getNickname(),
                seat.getId(),
                seat.getSeatNumber(),
                seat.getPerformance().getName(),
                seat.getPerformance().getPerformDate(),
                seat.getGrade().name(),
                seat.getPrice(),
                reservation.getStatus().name(),
                reservation.getReservedAt(),
                reservation.getCancelledAt()
        );
    }
}

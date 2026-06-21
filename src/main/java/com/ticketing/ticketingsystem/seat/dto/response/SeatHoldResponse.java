package com.ticketing.ticketingsystem.seat.dto.response;

import com.ticketing.ticketingsystem.seat.domain.Seat;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class SeatHoldResponse {

    private Long   seatId;
    private String seatNumber;
    private String grade;
    private long   price;
    private long   holdTtlSeconds;

    public static SeatHoldResponse of(Seat seat, long holdTtlSeconds) {
        return new SeatHoldResponse(
                seat.getId(),
                seat.getSeatNumber(),
                seat.getGrade().name(),
                seat.getPrice(),
                holdTtlSeconds
        );
    }
}

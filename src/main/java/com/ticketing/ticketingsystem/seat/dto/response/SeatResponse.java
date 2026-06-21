package com.ticketing.ticketingsystem.seat.dto.response;

import com.ticketing.ticketingsystem.seat.domain.Seat;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class SeatResponse {

    private Long id;
    private String seatNumber;
    private String grade;
    private long price;
    private String status;

    public static SeatResponse from(Seat seat) {
        return new SeatResponse(
                seat.getId(),
                seat.getSeatNumber(),
                seat.getGrade().name(),
                seat.getPrice(),
                seat.getStatus().name()
        );
    }

    /** Redis hold 상태를 반영한 응답. AVAILABLE 좌석이 hold 중이면 status=HOLDING으로 파생. */
    public static SeatResponse from(Seat seat, boolean holding) {
        String status = (holding && seat.getStatus().name().equals("AVAILABLE"))
                ? "HOLDING"
                : seat.getStatus().name();
        return new SeatResponse(
                seat.getId(),
                seat.getSeatNumber(),
                seat.getGrade().name(),
                seat.getPrice(),
                status
        );
    }
}

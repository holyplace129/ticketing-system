package com.ticketing.ticketingsystem.reservation.dto.request;

import jakarta.validation.constraints.NotNull;
import lombok.Getter;

@Getter
public class CreateReservationRequest {

    @NotNull
    private Long performanceId;

    @NotNull
    private Long seatId;
}

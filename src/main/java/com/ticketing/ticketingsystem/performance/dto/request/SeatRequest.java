package com.ticketing.ticketingsystem.performance.dto.request;

import com.ticketing.ticketingsystem.seat.domain.SeatGrade;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;

@Getter
public class SeatRequest {

    @NotBlank
    private String seatNumber;

    @NotNull
    private SeatGrade grade;

    @Min(value = 0, message = "가격은 0원 이상이어야 합니다.")
    private long price;
}

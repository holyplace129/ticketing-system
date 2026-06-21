package com.ticketing.ticketingsystem.performance.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.List;

@Getter
public class CreatePerformanceRequest {

    @NotBlank
    @Size(max = 200, message = "공연명은 200자 이하여야 합니다.")
    private String name;

    private String description;

    @NotBlank
    private String venue;

    @NotNull
    @Future(message = "공연 일시는 현재 이후여야 합니다.")
    private LocalDateTime performDate;

    @NotEmpty(message = "좌석 정보는 1개 이상이어야 합니다.")
    @Valid
    private List<SeatRequest> seats;
}

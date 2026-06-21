package com.ticketing.ticketingsystem.performance.dto.request;

import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
public class UpdatePerformanceRequest {

    @NotBlank
    @Size(max = 200, message = "공연명은 200자 이하여야 합니다.")
    private String name;

    private String description;

    @NotBlank
    private String venue;

    @NotNull
    @Future(message = "공연 일시는 현재 이후여야 합니다.")
    private LocalDateTime performDate;
}

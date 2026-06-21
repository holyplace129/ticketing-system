package com.ticketing.ticketingsystem.performance.dto.response;

import com.ticketing.ticketingsystem.performance.domain.Performance;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
@AllArgsConstructor
public class PerformanceSummaryResponse {

    private Long id;
    private String name;
    private String venue;
    private LocalDateTime performDate;
    private int totalSeats;
    private String status;

    public static PerformanceSummaryResponse from(Performance performance) {
        return new PerformanceSummaryResponse(
                performance.getId(),
                performance.getName(),
                performance.getVenue(),
                performance.getPerformDate(),
                performance.getTotalSeats(),
                performance.getStatus().name()
        );
    }
}

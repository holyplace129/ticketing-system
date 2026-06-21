package com.ticketing.ticketingsystem.performance.dto.response;

import com.ticketing.ticketingsystem.performance.domain.Performance;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
@AllArgsConstructor
public class PerformanceResponse {

    private Long id;
    private String name;
    private String description;
    private String venue;
    private LocalDateTime performDate;
    private int totalSeats;
    private String status;
    private LocalDateTime createdAt;

    public static PerformanceResponse from(Performance performance) {
        return new PerformanceResponse(
                performance.getId(),
                performance.getName(),
                performance.getDescription(),
                performance.getVenue(),
                performance.getPerformDate(),
                performance.getTotalSeats(),
                performance.getStatus().name(),
                performance.getCreatedAt()
        );
    }
}

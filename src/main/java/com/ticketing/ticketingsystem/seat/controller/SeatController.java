package com.ticketing.ticketingsystem.seat.controller;

import com.ticketing.ticketingsystem.common.response.ApiResponse;
import com.ticketing.ticketingsystem.seat.domain.SeatGrade;
import com.ticketing.ticketingsystem.seat.dto.response.SeatResponse;
import com.ticketing.ticketingsystem.seat.service.SeatService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/performances/{performanceId}/seats")
@RequiredArgsConstructor
public class SeatController {

    private final SeatService seatService;

    @GetMapping
    public ResponseEntity<ApiResponse<List<SeatResponse>>> getSeats(
            @PathVariable Long performanceId,
            @RequestParam(required = false) SeatGrade grade,
            @RequestParam(required = false) String status) {
        return ResponseEntity.ok(ApiResponse.ok(seatService.getSeats(performanceId, grade, status)));
    }
}

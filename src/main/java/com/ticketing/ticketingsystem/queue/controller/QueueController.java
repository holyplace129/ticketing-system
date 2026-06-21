package com.ticketing.ticketingsystem.queue.controller;

import com.ticketing.ticketingsystem.common.response.ApiResponse;
import com.ticketing.ticketingsystem.common.security.UserPrincipal;
import com.ticketing.ticketingsystem.queue.dto.response.QueueStatusResponse;
import com.ticketing.ticketingsystem.queue.service.WaitingQueueService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/queue")
@RequiredArgsConstructor
public class QueueController {

    private final WaitingQueueService waitingQueueService;

    @PostMapping("/{performanceId}/enter")
    public ResponseEntity<ApiResponse<QueueStatusResponse>> enter(
            @PathVariable Long performanceId,
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(ApiResponse.ok(
                waitingQueueService.enter(performanceId, principal.getUserId())));
    }

    @GetMapping("/{performanceId}/status")
    public ResponseEntity<ApiResponse<QueueStatusResponse>> status(
            @PathVariable Long performanceId,
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(ApiResponse.ok(
                waitingQueueService.getStatus(performanceId, principal.getUserId())));
    }

    @DeleteMapping("/{performanceId}/leave")
    public ResponseEntity<ApiResponse<Void>> leave(
            @PathVariable Long performanceId,
            @AuthenticationPrincipal UserPrincipal principal) {
        waitingQueueService.remove(performanceId, principal.getUserId());
        return ResponseEntity.ok(ApiResponse.ok(null));
    }
}

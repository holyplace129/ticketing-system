package com.ticketing.ticketingsystem.seat.controller;

import com.ticketing.ticketingsystem.common.exception.CustomException;
import com.ticketing.ticketingsystem.common.exception.ErrorCode;
import com.ticketing.ticketingsystem.common.response.ApiResponse;
import com.ticketing.ticketingsystem.common.security.UserPrincipal;
import com.ticketing.ticketingsystem.queue.service.WaitingQueueService;
import com.ticketing.ticketingsystem.seat.domain.Seat;
import com.ticketing.ticketingsystem.seat.domain.SeatStatus;
import com.ticketing.ticketingsystem.seat.dto.response.SeatHoldResponse;
import com.ticketing.ticketingsystem.seat.service.SeatHoldService;
import com.ticketing.ticketingsystem.seat.service.SeatService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/seats")
@RequiredArgsConstructor
public class SeatHoldController {

    private final SeatService          seatService;
    private final SeatHoldService      seatHoldService;
    private final WaitingQueueService  waitingQueueService;

    @PostMapping("/{seatId}/hold")
    public ResponseEntity<ApiResponse<SeatHoldResponse>> hold(
            @PathVariable Long seatId,
            @AuthenticationPrincipal UserPrincipal principal) {

        Long userId = principal.getUserId();
        Seat seat   = seatService.findSeatWithPerformance(seatId);
        Long performanceId = seat.getPerformance().getId();

        waitingQueueService.validatePassToken(performanceId, userId);

        if (seat.getStatus() == SeatStatus.RESERVED) {
            throw new CustomException(ErrorCode.SEAT_ALREADY_RESERVED);
        }

        long result = seatHoldService.acquire(performanceId, seatId, userId);
        return switch ((int) result) {
            case 1, 2 -> ResponseEntity.ok(
                    ApiResponse.ok(SeatHoldResponse.of(seat, SeatHoldService.HOLD_TTL_SECONDS)));
            case  0   -> throw new CustomException(ErrorCode.SEAT_HOLD_BY_OTHERS);
            case -1   -> throw new CustomException(ErrorCode.SEAT_HOLD_ALREADY_EXISTS);
            default   -> throw new CustomException(ErrorCode.SEAT_NOT_FOUND);
        };
    }

    @DeleteMapping("/{seatId}/hold")
    public ResponseEntity<ApiResponse<Void>> release(
            @PathVariable Long seatId,
            @AuthenticationPrincipal UserPrincipal principal) {

        Long userId = principal.getUserId();
        Seat seat   = seatService.findSeatWithPerformance(seatId);
        Long performanceId = seat.getPerformance().getId();

        long result = seatHoldService.releaseByKeys(seatId, performanceId, userId);
        return switch ((int) result) {
            case  1  -> ResponseEntity.ok(ApiResponse.ok(null));
            case  0  -> throw new CustomException(ErrorCode.SEAT_HOLD_ACCESS_DENIED);
            default  -> throw new CustomException(ErrorCode.SEAT_HOLD_NOT_FOUND);
        };
    }
}

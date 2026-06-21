package com.ticketing.ticketingsystem.reservation.controller;

import com.ticketing.ticketingsystem.common.response.ApiResponse;
import com.ticketing.ticketingsystem.common.security.UserPrincipal;
import com.ticketing.ticketingsystem.reservation.dto.request.CreateReservationRequest;
import com.ticketing.ticketingsystem.reservation.dto.response.ReservationResponse;
import com.ticketing.ticketingsystem.reservation.service.ReservationFacade;
import com.ticketing.ticketingsystem.reservation.service.ReservationService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/reservations")
@RequiredArgsConstructor
public class ReservationController {

    private final ReservationFacade reservationFacade;
    private final ReservationService reservationService;

    @PostMapping
    public ResponseEntity<ApiResponse<ReservationResponse>> create(
            @AuthenticationPrincipal UserPrincipal principal,
            @RequestBody @Valid CreateReservationRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(reservationFacade.create(principal.getUserId(), request)));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<ReservationResponse>> getOne(@PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.ok(reservationService.getOne(id)));
    }

    @GetMapping
    public ResponseEntity<ApiResponse<List<ReservationResponse>>> getMyReservations(
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(ApiResponse.ok(
                reservationService.getMyReservations(principal.getUserId())));
    }

    @PatchMapping("/{id}/cancel")
    public ResponseEntity<ApiResponse<ReservationResponse>> cancel(
            @PathVariable Long id,
            @AuthenticationPrincipal UserPrincipal principal) {
        return ResponseEntity.ok(ApiResponse.ok(
                reservationService.cancel(id, principal.getUserId())));
    }
}

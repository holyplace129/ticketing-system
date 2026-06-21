package com.ticketing.ticketingsystem.user.controller;

import com.ticketing.ticketingsystem.common.response.ApiResponse;
import com.ticketing.ticketingsystem.common.security.UserPrincipal;
import com.ticketing.ticketingsystem.user.dto.request.LoginRequest;
import com.ticketing.ticketingsystem.user.dto.request.RefreshRequest;
import com.ticketing.ticketingsystem.user.dto.request.SignUpRequest;
import com.ticketing.ticketingsystem.user.dto.response.LoginResponse;
import com.ticketing.ticketingsystem.user.dto.response.TokenResponse;
import com.ticketing.ticketingsystem.user.dto.response.UserResponse;
import com.ticketing.ticketingsystem.user.service.UserService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;

    @PostMapping("/signup")
    public ResponseEntity<ApiResponse<UserResponse>> signUp(
            @RequestBody @Valid SignUpRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(userService.signUp(request)));
    }

    @PostMapping("/login")
    public ResponseEntity<ApiResponse<LoginResponse>> login(
            @RequestBody @Valid LoginRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(userService.login(request)));
    }

    @PostMapping("/refresh")
    public ResponseEntity<ApiResponse<TokenResponse>> refresh(
            @RequestBody @Valid RefreshRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(userService.refresh(request.getRefreshToken())));
    }

    @PostMapping("/logout")
    public ResponseEntity<ApiResponse<Void>> logout(
            @AuthenticationPrincipal UserPrincipal principal) {
        userService.logout(principal.getUserId());
        return ResponseEntity.ok(ApiResponse.ok());
    }
}

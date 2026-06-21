package com.ticketing.ticketingsystem.performance.controller;

import com.ticketing.ticketingsystem.common.response.ApiResponse;
import com.ticketing.ticketingsystem.common.response.PageResponse;
import com.ticketing.ticketingsystem.performance.dto.request.CreatePerformanceRequest;
import com.ticketing.ticketingsystem.performance.dto.request.UpdatePerformanceRequest;
import com.ticketing.ticketingsystem.performance.dto.response.PerformanceResponse;
import com.ticketing.ticketingsystem.performance.dto.response.PerformanceSummaryResponse;
import com.ticketing.ticketingsystem.performance.service.PerformanceService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/performances")
@RequiredArgsConstructor
public class PerformanceController {

    private final PerformanceService performanceService;

    @PostMapping
    public ResponseEntity<ApiResponse<PerformanceResponse>> create(
            @RequestBody @Valid CreatePerformanceRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(performanceService.create(request)));
    }

    @GetMapping
    public ResponseEntity<ApiResponse<PageResponse<PerformanceSummaryResponse>>> getList(
            @PageableDefault(size = 20, sort = "createdAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return ResponseEntity.ok(ApiResponse.ok(performanceService.getList(pageable)));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<PerformanceResponse>> getOne(@PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.ok(performanceService.getOne(id)));
    }

    @PatchMapping("/{id}")
    public ResponseEntity<ApiResponse<PerformanceResponse>> update(
            @PathVariable Long id,
            @RequestBody @Valid UpdatePerformanceRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(performanceService.update(id, request)));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<ApiResponse<Void>> delete(@PathVariable Long id) {
        performanceService.delete(id);
        return ResponseEntity.ok(ApiResponse.ok("공연이 종료 처리되었습니다."));
    }
}

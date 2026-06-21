package com.ticketing.ticketingsystem.payment.controller;

import com.ticketing.ticketingsystem.common.exception.CustomException;
import com.ticketing.ticketingsystem.common.exception.ErrorCode;
import com.ticketing.ticketingsystem.common.response.ApiResponse;
import com.ticketing.ticketingsystem.payment.dto.request.PaymentWebhookRequest;
import com.ticketing.ticketingsystem.payment.service.PaymentService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * 실제 PG가 결제 결과를 통지해오는 자리를 흉내낸 엔드포인트.
 * 우리 사용자 JWT를 들고 오지 않으므로(SecurityConfig PUBLIC_URLS) 시크릿 헤더로 별도 인증한다.
 */
@Slf4j
@RestController
@RequestMapping("/api/payments")
@RequiredArgsConstructor
public class PaymentWebhookController {

    private final PaymentService paymentService;

    @Value("${payment.webhook.secret}")
    private String webhookSecret;

    @PostMapping("/{paymentId}/webhook")
    public ResponseEntity<ApiResponse<Void>> webhook(
            @PathVariable Long paymentId,
            @RequestHeader("X-Payment-Webhook-Secret") String secret,
            @RequestBody @Valid PaymentWebhookRequest request) {

        if (!webhookSecret.equals(secret)) {
            throw new CustomException(ErrorCode.PAYMENT_WEBHOOK_UNAUTHORIZED);
        }
        try {
            paymentService.handleResult(paymentId, request.getResult());
        } catch (OptimisticLockingFailureException e) {
            // 거의 같은 순간 다른 결과가 먼저 반영됨 — 이미 끝난 결제이므로 PG에게는 그냥 정상 응답
            log.warn("Lost race on payment result, another result already applied. paymentId={}", paymentId);
        }
        return ResponseEntity.ok(ApiResponse.ok());
    }
}

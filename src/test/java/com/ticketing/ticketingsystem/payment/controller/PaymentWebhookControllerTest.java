package com.ticketing.ticketingsystem.payment.controller;

import com.ticketing.ticketingsystem.common.exception.CustomException;
import com.ticketing.ticketingsystem.common.exception.ErrorCode;
import com.ticketing.ticketingsystem.payment.domain.PaymentResult;
import com.ticketing.ticketingsystem.payment.dto.request.PaymentWebhookRequest;
import com.ticketing.ticketingsystem.payment.service.PaymentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class PaymentWebhookControllerTest {

    private PaymentWebhookController controller;

    @Mock
    private PaymentService paymentService;

    private static final String SECRET = "test-webhook-secret";

    @BeforeEach
    void setUp() {
        controller = new PaymentWebhookController(paymentService);
        ReflectionTestUtils.setField(controller, "webhookSecret", SECRET);
    }

    private PaymentWebhookRequest request(PaymentResult result) {
        PaymentWebhookRequest req = new PaymentWebhookRequest();
        ReflectionTestUtils.setField(req, "result", result);
        return req;
    }

    @Test
    @DisplayName("시크릿이 일치하면 PaymentService.handleResult를 호출하고 200을 반환한다")
    void webhook_correctSecret_callsHandleResultAndReturns200() {
        ResponseEntity<?> response = controller.webhook(1L, SECRET, request(PaymentResult.SUCCESS));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(paymentService).handleResult(1L, PaymentResult.SUCCESS);
    }

    @Test
    @DisplayName("시크릿이 틀리면 PAYMENT_WEBHOOK_UNAUTHORIZED 예외가 발생하고 handleResult는 호출되지 않는다")
    void webhook_wrongSecret_throwsUnauthorized() {
        assertThatThrownBy(() -> controller.webhook(1L, "wrong-secret", request(PaymentResult.SUCCESS)))
                .isInstanceOf(CustomException.class)
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(ErrorCode.PAYMENT_WEBHOOK_UNAUTHORIZED));
        verify(paymentService, never()).handleResult(any(), any());
    }
}

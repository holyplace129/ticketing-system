package com.ticketing.ticketingsystem.payment.dto.request;

import com.ticketing.ticketingsystem.payment.domain.PaymentResult;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;

@Getter
public class PaymentWebhookRequest {

    @NotNull
    private PaymentResult result;
}

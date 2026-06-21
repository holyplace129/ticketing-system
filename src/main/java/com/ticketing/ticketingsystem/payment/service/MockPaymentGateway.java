package com.ticketing.ticketingsystem.payment.service;

import com.ticketing.ticketingsystem.payment.domain.PaymentResult;
import com.ticketing.ticketingsystem.payment.event.PaymentRequestedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Instant;
import java.util.Random;

/**
 * 실제 PG 대신 결제 결과를 흉내내는 컴포넌트.
 * 예매 트랜잭션이 커밋된 뒤(AFTER_COMMIT)에만 콜백을 예약한다 —
 * 커밋 전에 예약하면 아직 존재하지 않는 Payment row를 다른 스레드가 보려는 경쟁 상태가 생길 수 있다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MockPaymentGateway {

    private final TaskScheduler taskScheduler;
    private final PaymentService paymentService;
    private final Random random = new Random();

    @Value("${payment.mock.success-rate:0.9}")
    private double successRate;

    @Value("${payment.mock.delay-min-seconds:2}")
    private int delayMinSeconds;

    @Value("${payment.mock.delay-max-seconds:5}")
    private int delayMaxSeconds;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onPaymentRequested(PaymentRequestedEvent event) {
        int delaySeconds = delayMinSeconds + random.nextInt(delayMaxSeconds - delayMinSeconds + 1);
        PaymentResult result = random.nextDouble() < successRate ? PaymentResult.SUCCESS : PaymentResult.FAILED;

        taskScheduler.schedule(
                () -> {
                    try {
                        paymentService.handleResult(event.paymentId(), result);
                    } catch (OptimisticLockingFailureException e) {
                        log.warn("Lost race on payment result, another result already applied. paymentId={}",
                                event.paymentId());
                    }
                },
                Instant.now().plusSeconds(delaySeconds)
        );
        log.info("Mock PG scheduled. paymentId={}, result={}, delaySeconds={}",
                event.paymentId(), result, delaySeconds);
    }
}

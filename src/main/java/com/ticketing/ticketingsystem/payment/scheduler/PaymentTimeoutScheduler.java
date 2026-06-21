package com.ticketing.ticketingsystem.payment.scheduler;

import com.ticketing.ticketingsystem.payment.service.PaymentService;
import com.ticketing.ticketingsystem.reservation.repository.ReservationRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 결제 대기(PENDING) 시간이 너무 길어진 예매를 정리한다.
 * 지금은 단일 인스턴스라 분산락 없이 동작 — 인스턴스를 늘리면 아래 메서드 본문을
 * redissonClient.getLock("scheduler:payment-timeout")로 감싸는 한 줄만 추가하면 된다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentTimeoutScheduler {

    private final ReservationRepository reservationRepository;
    private final PaymentService paymentService;

    @Value("${payment.timeout-minutes:10}")
    private int timeoutMinutes;

    @Scheduled(fixedRate = 60_000)
    public void expireStalePendingReservations() {
        LocalDateTime threshold = LocalDateTime.now().minusMinutes(timeoutMinutes);
        List<Long> expiredIds = reservationRepository.findExpiredPendingIds(threshold);

        for (Long reservationId : expiredIds) {
            try {
                paymentService.expireByTimeout(reservationId);
            } catch (OptimisticLockingFailureException e) {
                // 거의 같은 순간 웹훅이 먼저 처리함 — 정상적인 멱등 충돌, 에러 아님
                log.info("Skipped expiring reservationId={}, already resolved by a concurrent webhook", reservationId);
            } catch (Exception e) {
                log.error("Failed to expire pending reservation. reservationId={}", reservationId, e);
            }
        }
        if (!expiredIds.isEmpty()) {
            log.info("Expired {} pending reservations past payment timeout", expiredIds.size());
        }
    }
}

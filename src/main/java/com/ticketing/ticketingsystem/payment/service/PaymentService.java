package com.ticketing.ticketingsystem.payment.service;

import com.ticketing.ticketingsystem.common.exception.CustomException;
import com.ticketing.ticketingsystem.common.exception.ErrorCode;
import com.ticketing.ticketingsystem.payment.domain.Payment;
import com.ticketing.ticketingsystem.payment.domain.PaymentResult;
import com.ticketing.ticketingsystem.payment.domain.PaymentStatus;
import com.ticketing.ticketingsystem.payment.event.PaymentRequestedEvent;
import com.ticketing.ticketingsystem.payment.repository.PaymentRepository;
import com.ticketing.ticketingsystem.performance.domain.PerformanceStatus;
import com.ticketing.ticketingsystem.reservation.domain.Reservation;
import com.ticketing.ticketingsystem.reservation.domain.ReservationStatus;
import com.ticketing.ticketingsystem.reservation.repository.ReservationRepository;
import com.ticketing.ticketingsystem.seat.domain.Seat;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentService {

    private final PaymentRepository paymentRepository;
    private final ReservationRepository reservationRepository;
    private final ApplicationEventPublisher eventPublisher;

    /** 예매 생성과 같은 트랜잭션 안에서 호출됨. 실제 Mock PG 호출은 커밋 후로 미뤄진다. */
    @Transactional
    public Payment createPendingPayment(Reservation reservation) {
        Payment payment = paymentRepository.save(Payment.create(reservation, reservation.getSeat().getPrice()));
        eventPublisher.publishEvent(new PaymentRequestedEvent(payment.getId()));
        return payment;
    }

    /** Mock PG의 자동 콜백과 수동 웹훅 호출이 공통으로 거치는 처리 경로. */
    @Transactional
    public void handleResult(Long paymentId, PaymentResult result) {
        Payment payment = paymentRepository.findByIdWithReservation(paymentId)
                .orElseThrow(() -> new CustomException(ErrorCode.PAYMENT_NOT_FOUND));
        Reservation reservation = payment.getReservation();

        // Payment 자체는 아직 PENDING이어도, 예매가 사용자의 직접 취소 등 다른 경로로 이미
        // PENDING을 벗어났으면 reservation.confirm()이 RESERVATION_NOT_PENDING으로 깨진다 —
        // 두 상태를 함께 확인해야 한다 (실제로 취소 직후 콜백이 도착하는 시나리오에서 발견됨).
        boolean alreadyResolved = payment.getStatus() != PaymentStatus.PENDING
                || reservation.getStatus() != ReservationStatus.PENDING;
        if (alreadyResolved) {
            handleAlreadyResolved(payment, result);
            return;
        }

        if (result == PaymentResult.SUCCESS) {
            payment.markSuccess();
            reservation.confirm();
        } else {
            payment.markFailed();
            compensate(reservation);
        }
    }

    /** 결제 대기 중인 예매를 사용자가 직접 취소할 때(ReservationService.cancel) 같이 호출됨. */
    @Transactional
    public void cancelPendingPaymentIfAny(Reservation reservation) {
        paymentRepository.findByReservationId(reservation.getId())
                .filter(p -> p.getStatus() == PaymentStatus.PENDING)
                .ifPresent(Payment::markFailed);
    }

    /** 타임아웃 스케줄러 전용 — 결제 대기 시간이 끝난 예매를 정리한다. 건마다 독립 트랜잭션. */
    @Transactional
    public void expireByTimeout(Long reservationId) {
        Reservation reservation = reservationRepository.findByIdWithDetails(reservationId)
                .orElseThrow(() -> new CustomException(ErrorCode.RESERVATION_NOT_FOUND));
        if (reservation.getStatus() != ReservationStatus.PENDING) {
            return; // 이미 다른 경로(웹훅)로 처리됨 — 멱등
        }

        paymentRepository.findByReservationId(reservationId).ifPresent(Payment::markFailed);
        compensate(reservation);
    }

    /**
     * 이미 끝난 결제, 또는 Payment는 PENDING이어도 예매가 다른 경로로 이미 PENDING을 벗어난 경우.
     * - 같은 결과의 단순 중복 호출 → 그냥 무시 (재시도를 유발하면 안 되므로 항상 조용히 끝남)
     * - SUCCESS인데 예매가 이미 CANCELLED(취소/타임아웃/이전 FAILED) → "늦게 도착한 성공"으로 플래그만 남김.
     *   좌석이 이미 다른 사람에게 팔렸을 수 있어 자동으로 되돌리지 않는다.
     * - Payment가 아직 PENDING인데 예매만 먼저 CANCELLED된 경우(안전망) → Payment도 마무리 지어
     *   영원히 PENDING으로 남는 고아 row가 되지 않게 한다.
     */
    private void handleAlreadyResolved(Payment payment, PaymentResult result) {
        boolean reservationAlreadyCancelled = payment.getReservation().getStatus() == ReservationStatus.CANCELLED;

        if (payment.getStatus() == PaymentStatus.PENDING && reservationAlreadyCancelled) {
            payment.markFailed();
        }
        if (result == PaymentResult.SUCCESS && reservationAlreadyCancelled) {
            payment.markLateArrival();
            log.warn("Late payment success after reservation already cancelled. paymentId={}, reservationId={}",
                    payment.getId(), payment.getReservation().getId());
        }
    }

    private void compensate(Reservation reservation) {
        if (reservation.getStatus() == ReservationStatus.CANCELLED) {
            return; // 멱등 — 이미 정리됨
        }
        reservation.cancel();
        Seat seat = reservation.getSeat();
        seat.release();
        if (seat.getPerformance().getStatus() == PerformanceStatus.SOLD_OUT) {
            seat.getPerformance().reopen();
        }
    }
}

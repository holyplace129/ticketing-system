package com.ticketing.ticketingsystem.payment.service;

import com.ticketing.ticketingsystem.common.exception.CustomException;
import com.ticketing.ticketingsystem.common.exception.ErrorCode;
import com.ticketing.ticketingsystem.payment.domain.Payment;
import com.ticketing.ticketingsystem.payment.domain.PaymentResult;
import com.ticketing.ticketingsystem.payment.domain.PaymentStatus;
import com.ticketing.ticketingsystem.payment.event.PaymentRequestedEvent;
import com.ticketing.ticketingsystem.payment.repository.PaymentRepository;
import com.ticketing.ticketingsystem.performance.domain.Performance;
import com.ticketing.ticketingsystem.performance.domain.PerformanceStatus;
import com.ticketing.ticketingsystem.reservation.domain.Reservation;
import com.ticketing.ticketingsystem.reservation.domain.ReservationStatus;
import com.ticketing.ticketingsystem.reservation.repository.ReservationRepository;
import com.ticketing.ticketingsystem.seat.domain.Seat;
import com.ticketing.ticketingsystem.seat.domain.SeatGrade;
import com.ticketing.ticketingsystem.seat.domain.SeatStatus;
import com.ticketing.ticketingsystem.user.domain.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class PaymentServiceTest {

    @InjectMocks
    private PaymentService paymentService;

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private ReservationRepository reservationRepository;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    private User user;
    private Performance performance;
    private Seat seat;
    private Reservation reservation;
    private Payment payment;

    @BeforeEach
    void setUp() {
        user = User.create("test@test.com", "encoded_pw", "테스터");
        performance = Performance.create("테스트 공연", "설명", "서울", LocalDateTime.now().plusDays(30), 10);
        seat = Seat.create(performance, "A1", SeatGrade.A, 50000L);
        seat.reserve();
        reservation = Reservation.create(user, seat);
        ReflectionTestUtils.setField(reservation, "id", 1L);
        payment = Payment.create(reservation, 50000L);
        ReflectionTestUtils.setField(payment, "id", 100L);
    }

    @Test
    @DisplayName("createPendingPayment은 PENDING Payment를 저장하고 PaymentRequestedEvent를 발행한다")
    void createPendingPayment_savesPendingPaymentAndPublishesEvent() {
        given(paymentRepository.save(any())).willAnswer(inv -> inv.getArgument(0));

        Payment saved = paymentService.createPendingPayment(reservation);

        assertThat(saved.getStatus()).isEqualTo(PaymentStatus.PENDING);
        verify(eventPublisher).publishEvent(any(PaymentRequestedEvent.class));
    }

    @Test
    @DisplayName("SUCCESS 웹훅 처리 시 Payment는 SUCCESS, Reservation은 CONFIRMED가 된다")
    void handleResult_success_confirmsReservation() {
        given(paymentRepository.findByIdWithReservation(100L)).willReturn(Optional.of(payment));

        paymentService.handleResult(100L, PaymentResult.SUCCESS);

        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.SUCCESS);
        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.CONFIRMED);
    }

    @Test
    @DisplayName("FAILED 웹훅 처리 시 Payment는 FAILED, Reservation은 CANCELLED, 좌석은 AVAILABLE로 복구된다")
    void handleResult_failed_cancelsReservationAndReleasesSeat() {
        given(paymentRepository.findByIdWithReservation(100L)).willReturn(Optional.of(payment));

        paymentService.handleResult(100L, PaymentResult.FAILED);

        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.CANCELLED);
        assertThat(seat.getStatus()).isEqualTo(SeatStatus.AVAILABLE);
    }

    @Test
    @DisplayName("FAILED 처리 후 매진 상태였던 공연은 판매 중으로 복구된다")
    void handleResult_failed_reopensSoldOutPerformance() {
        performance.soldOut();
        given(paymentRepository.findByIdWithReservation(100L)).willReturn(Optional.of(payment));

        paymentService.handleResult(100L, PaymentResult.FAILED);

        assertThat(performance.getStatus()).isEqualTo(PerformanceStatus.ON_SALE);
    }

    @Test
    @DisplayName("이미 SUCCESS로 끝난 결제에 같은 결과가 다시 와도 상태가 바뀌지 않는다 (멱등)")
    void handleResult_duplicateSuccess_isNoOp() {
        payment.markSuccess();
        reservation.confirm();
        given(paymentRepository.findByIdWithReservation(100L)).willReturn(Optional.of(payment));

        paymentService.handleResult(100L, PaymentResult.SUCCESS);

        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.SUCCESS);
        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(payment.isLateArrival()).isFalse();
    }

    @Test
    @DisplayName("타임아웃으로 이미 취소된 예매에 늦게 SUCCESS가 도착하면 되돌리지 않고 lateArrival만 표시한다")
    void handleResult_lateSuccessAfterExpiry_marksLateArrivalWithoutReverting() {
        payment.markFailed();      // 스케줄러가 타임아웃으로 이미 처리했다고 가정
        reservation.cancel();
        seat.release();
        given(paymentRepository.findByIdWithReservation(100L)).willReturn(Optional.of(payment));

        paymentService.handleResult(100L, PaymentResult.SUCCESS);

        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.CANCELLED); // 되돌리지 않음
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.FAILED);            // Payment도 그대로
        assertThat(payment.isLateArrival()).isTrue();
    }

    @Test
    @DisplayName("늦게 도착한 FAILED는 lateArrival로 표시하지 않는다 (둘 다 실패로 일치)")
    void handleResult_lateFailedAfterExpiry_doesNotMarkLateArrival() {
        payment.markFailed();
        reservation.cancel();
        given(paymentRepository.findByIdWithReservation(100L)).willReturn(Optional.of(payment));

        paymentService.handleResult(100L, PaymentResult.FAILED);

        assertThat(payment.isLateArrival()).isFalse();
    }

    @Test
    @DisplayName("사용자가 결제 대기 중 예매를 직접 취소한 뒤(Payment는 아직 PENDING) SUCCESS가 와도 " +
            "예외 없이 처리되고 lateArrival로 표시된다")
    void handleResult_successAfterUserCancelledWhilePending_doesNotThrowAndMarksLateArrival() {
        // ReservationService.cancel()이 paymentService.cancelPendingPaymentIfAny()를 안 불렀다고 가정한
        // 최악의 경우(안전망 테스트) — Payment는 여전히 PENDING인데 Reservation만 CANCELLED.
        reservation.cancel();
        given(paymentRepository.findByIdWithReservation(100L)).willReturn(Optional.of(payment));

        paymentService.handleResult(100L, PaymentResult.SUCCESS);

        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.FAILED); // 안전망이 마무리 지음
        assertThat(payment.isLateArrival()).isTrue();
        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.CANCELLED); // 되돌리지 않음
    }

    @Test
    @DisplayName("cancelPendingPaymentIfAny는 PENDING Payment를 FAILED로 마무리한다")
    void cancelPendingPaymentIfAny_pendingPayment_marksFailed() {
        given(paymentRepository.findByReservationId(1L)).willReturn(Optional.of(payment));

        paymentService.cancelPendingPaymentIfAny(reservation);

        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.FAILED);
    }

    @Test
    @DisplayName("cancelPendingPaymentIfAny는 이미 끝난 Payment는 건드리지 않는다")
    void cancelPendingPaymentIfAny_alreadyResolvedPayment_doesNothing() {
        payment.markSuccess();
        given(paymentRepository.findByReservationId(1L)).willReturn(Optional.of(payment));

        paymentService.cancelPendingPaymentIfAny(reservation);

        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.SUCCESS);
    }

    @Test
    @DisplayName("존재하지 않는 paymentId로 웹훅 처리 시 PAYMENT_NOT_FOUND 예외가 발생한다")
    void handleResult_paymentNotFound_throwsException() {
        given(paymentRepository.findByIdWithReservation(999L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> paymentService.handleResult(999L, PaymentResult.SUCCESS))
                .isInstanceOf(CustomException.class)
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(ErrorCode.PAYMENT_NOT_FOUND));
    }

    @Test
    @DisplayName("expireByTimeout은 PENDING 예매를 취소하고 좌석을 복구한다")
    void expireByTimeout_pendingReservation_cancelsAndReleasesSeat() {
        given(reservationRepository.findByIdWithDetails(1L)).willReturn(Optional.of(reservation));
        given(paymentRepository.findByReservationId(1L)).willReturn(Optional.of(payment));

        paymentService.expireByTimeout(1L);

        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.CANCELLED);
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(seat.getStatus()).isEqualTo(SeatStatus.AVAILABLE);
    }

    @Test
    @DisplayName("expireByTimeout은 이미 PENDING이 아닌(웹훅으로 먼저 처리된) 예매는 건드리지 않는다 (멱등)")
    void expireByTimeout_alreadyResolved_isNoOp() {
        payment.markSuccess();
        reservation.confirm();
        given(reservationRepository.findByIdWithDetails(1L)).willReturn(Optional.of(reservation));

        paymentService.expireByTimeout(1L);

        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.CONFIRMED);
        verify(paymentRepository, never()).findByReservationId(any());
    }
}

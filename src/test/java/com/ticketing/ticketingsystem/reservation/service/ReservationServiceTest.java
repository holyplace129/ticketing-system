package com.ticketing.ticketingsystem.reservation.service;

import com.ticketing.ticketingsystem.common.exception.CustomException;
import com.ticketing.ticketingsystem.common.exception.ErrorCode;
import com.ticketing.ticketingsystem.payment.service.PaymentService;
import com.ticketing.ticketingsystem.performance.domain.Performance;
import com.ticketing.ticketingsystem.reservation.domain.Reservation;
import com.ticketing.ticketingsystem.reservation.domain.ReservationStatus;
import com.ticketing.ticketingsystem.reservation.dto.request.CreateReservationRequest;
import com.ticketing.ticketingsystem.reservation.dto.response.ReservationResponse;
import com.ticketing.ticketingsystem.reservation.repository.ReservationRepository;
import com.ticketing.ticketingsystem.seat.domain.Seat;
import com.ticketing.ticketingsystem.seat.domain.SeatGrade;
import com.ticketing.ticketingsystem.seat.domain.SeatStatus;
import com.ticketing.ticketingsystem.seat.repository.SeatRepository;
import com.ticketing.ticketingsystem.user.domain.User;
import com.ticketing.ticketingsystem.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class ReservationServiceTest {

    @InjectMocks
    private ReservationService reservationService;

    @Mock
    private ReservationRepository reservationRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private SeatRepository seatRepository;

    @Mock
    private PaymentService paymentService;

    private User user;
    private Performance performance;
    private Seat seat;

    @BeforeEach
    void setUp() {
        user = User.create("test@test.com", "encoded_pw", "테스터");
        ReflectionTestUtils.setField(user, "id", 1L);

        performance = Performance.create(
                "테스트 공연", "설명", "서울",
                LocalDateTime.now().plusDays(30), 100
        );

        seat = Seat.create(performance, "A1", SeatGrade.A, 50000L);
        ReflectionTestUtils.setField(seat, "id", 10L);
    }

    private CreateReservationRequest createRequest(Long seatId) {
        CreateReservationRequest req = new CreateReservationRequest();
        ReflectionTestUtils.setField(req, "seatId", seatId);
        return req;
    }

    private Reservation buildReservation() {
        Reservation r = Reservation.create(user, seat);
        ReflectionTestUtils.setField(r, "id", 100L);
        return r;
    }

    // ─── create ───────────────────────────────────────────────────────────

    @Test
    @DisplayName("예매 생성 성공 시 좌석 상태가 RESERVED로 변경되고 예매가 저장된다")
    void create_success_seatBecomesReservedAndReservationIsSaved() {
        given(userRepository.findById(1L)).willReturn(Optional.of(user));
        given(seatRepository.findByIdWithPerformance(10L)).willReturn(Optional.of(seat));
        given(reservationRepository.save(any())).willAnswer(inv -> inv.getArgument(0));

        reservationService.create(1L, createRequest(10L));

        assertThat(seat.getStatus()).isEqualTo(SeatStatus.RESERVED);
        verify(reservationRepository).save(any(Reservation.class));
        verify(paymentService).createPendingPayment(any(Reservation.class));
    }

    @Test
    @DisplayName("예매 생성 성공 시 예매 상태는 결제 대기(PENDING)이다")
    void create_success_reservationStatusIsPending() {
        given(userRepository.findById(1L)).willReturn(Optional.of(user));
        given(seatRepository.findByIdWithPerformance(10L)).willReturn(Optional.of(seat));
        given(reservationRepository.save(any())).willAnswer(inv -> inv.getArgument(0));

        ReservationResponse response = reservationService.create(1L, createRequest(10L));

        assertThat(response.getStatus()).isEqualTo(ReservationStatus.PENDING.name());
    }

    @Test
    @DisplayName("존재하지 않는 사용자로 예매 시 USER_NOT_FOUND 예외가 발생한다")
    void create_userNotFound_throwsException() {
        given(userRepository.findById(99L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> reservationService.create(99L, createRequest(10L)))
                .isInstanceOf(CustomException.class)
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(ErrorCode.USER_NOT_FOUND));
    }

    @Test
    @DisplayName("존재하지 않는 좌석으로 예매 시 SEAT_NOT_FOUND 예외가 발생한다")
    void create_seatNotFound_throwsException() {
        given(userRepository.findById(1L)).willReturn(Optional.of(user));
        given(seatRepository.findByIdWithPerformance(99L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> reservationService.create(1L, createRequest(99L)))
                .isInstanceOf(CustomException.class)
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(ErrorCode.SEAT_NOT_FOUND));
    }

    @Test
    @DisplayName("종료된 공연의 좌석 예매 시 PERFORMANCE_ALREADY_ENDED 예외가 발생한다")
    void create_endedPerformance_throwsException() {
        performance.end();
        given(userRepository.findById(1L)).willReturn(Optional.of(user));
        given(seatRepository.findByIdWithPerformance(10L)).willReturn(Optional.of(seat));

        assertThatThrownBy(() -> reservationService.create(1L, createRequest(10L)))
                .isInstanceOf(CustomException.class)
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(ErrorCode.PERFORMANCE_ALREADY_ENDED));
    }

    @Test
    @DisplayName("매진된 공연의 좌석 예매 시 PERFORMANCE_SOLD_OUT 예외가 발생한다")
    void create_soldOutPerformance_throwsException() {
        performance.soldOut();
        given(userRepository.findById(1L)).willReturn(Optional.of(user));
        given(seatRepository.findByIdWithPerformance(10L)).willReturn(Optional.of(seat));

        assertThatThrownBy(() -> reservationService.create(1L, createRequest(10L)))
                .isInstanceOf(CustomException.class)
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(ErrorCode.PERFORMANCE_SOLD_OUT));
    }

    @Test
    @DisplayName("이미 예약된 좌석 예매 시 SEAT_ALREADY_RESERVED 예외가 발생한다")
    void create_seatAlreadyReserved_throwsException() {
        seat.reserve();
        given(userRepository.findById(1L)).willReturn(Optional.of(user));
        given(seatRepository.findByIdWithPerformance(10L)).willReturn(Optional.of(seat));

        assertThatThrownBy(() -> reservationService.create(1L, createRequest(10L)))
                .isInstanceOf(CustomException.class)
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(ErrorCode.SEAT_ALREADY_RESERVED));
    }

    // ─── cancel ───────────────────────────────────────────────────────────

    @Test
    @DisplayName("예매 취소 성공 시 상태가 CANCELLED가 되고 좌석이 해제된다")
    void cancel_success_reservationCancelledAndSeatReleased() {
        seat.reserve();
        Reservation reservation = buildReservation();
        given(reservationRepository.findByIdWithDetails(100L)).willReturn(Optional.of(reservation));

        reservationService.cancel(100L, 1L);

        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.CANCELLED);
        assertThat(seat.getStatus()).isEqualTo(SeatStatus.AVAILABLE);
    }

    @Test
    @DisplayName("예매 취소 후 매진 상태이던 공연이 판매 중으로 복구된다")
    void cancel_soldOutPerformance_reopensPerformance() {
        seat.reserve();
        performance.soldOut();
        Reservation reservation = buildReservation();
        given(reservationRepository.findByIdWithDetails(100L)).willReturn(Optional.of(reservation));

        reservationService.cancel(100L, 1L);

        assertThat(performance.getStatus()).isEqualTo(com.ticketing.ticketingsystem.performance.domain.PerformanceStatus.ON_SALE);
    }

    @Test
    @DisplayName("다른 사용자의 예매를 취소하면 RESERVATION_ACCESS_DENIED 예외가 발생한다")
    void cancel_notOwner_throwsAccessDeniedException() {
        Reservation reservation = buildReservation();
        given(reservationRepository.findByIdWithDetails(100L)).willReturn(Optional.of(reservation));

        assertThatThrownBy(() -> reservationService.cancel(100L, 999L))
                .isInstanceOf(CustomException.class)
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(ErrorCode.RESERVATION_ACCESS_DENIED));
    }

    @Test
    @DisplayName("존재하지 않는 예매 취소 시 RESERVATION_NOT_FOUND 예외가 발생한다")
    void cancel_notFound_throwsException() {
        given(reservationRepository.findByIdWithDetails(999L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> reservationService.cancel(999L, 1L))
                .isInstanceOf(CustomException.class)
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(ErrorCode.RESERVATION_NOT_FOUND));
    }

    // ─── getMyReservations ────────────────────────────────────────────────

    @Test
    @DisplayName("내 예매 목록 조회는 해당 사용자의 예매 전체를 반환한다")
    void getMyReservations_returnsUserReservations() {
        seat.reserve();
        Reservation r = buildReservation();
        given(reservationRepository.findByUserIdWithDetails(1L)).willReturn(List.of(r));

        List<ReservationResponse> result = reservationService.getMyReservations(1L);

        assertThat(result).hasSize(1);
    }
}

package com.ticketing.ticketingsystem.reservation.service;

import com.ticketing.ticketingsystem.common.exception.CustomException;
import com.ticketing.ticketingsystem.common.exception.ErrorCode;
import com.ticketing.ticketingsystem.payment.service.PaymentService;
import com.ticketing.ticketingsystem.performance.domain.PerformanceStatus;
import com.ticketing.ticketingsystem.reservation.domain.Reservation;
import com.ticketing.ticketingsystem.reservation.dto.request.CreateReservationRequest;
import com.ticketing.ticketingsystem.reservation.dto.response.ReservationResponse;
import com.ticketing.ticketingsystem.reservation.repository.ReservationRepository;
import com.ticketing.ticketingsystem.seat.domain.Seat;
import com.ticketing.ticketingsystem.seat.domain.SeatStatus;
import com.ticketing.ticketingsystem.seat.repository.SeatRepository;
import com.ticketing.ticketingsystem.user.domain.User;
import com.ticketing.ticketingsystem.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class ReservationService {

    private final ReservationRepository reservationRepository;
    private final UserRepository userRepository;
    private final SeatRepository seatRepository;
    private final PaymentService paymentService;

    @Transactional
    public ReservationResponse create(Long userId, CreateReservationRequest request) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new CustomException(ErrorCode.USER_NOT_FOUND));

        Seat seat = seatRepository.findByIdWithPerformance(request.getSeatId())
                .orElseThrow(() -> new CustomException(ErrorCode.SEAT_NOT_FOUND));

        PerformanceStatus perfStatus = seat.getPerformance().getStatus();
        if (perfStatus == PerformanceStatus.ENDED) {
            throw new CustomException(ErrorCode.PERFORMANCE_ALREADY_ENDED);
        }
        if (perfStatus == PerformanceStatus.SOLD_OUT) {
            throw new CustomException(ErrorCode.PERFORMANCE_SOLD_OUT);
        }

        seat.reserve();

        // Performance.soldOut()이 정의돼 있는데도 아무도 호출하지 않아서 공연 상태가
        // 좌석이 다 팔린 뒤에도 영원히 ON_SALE로 남아있던 버그 — 마지막 좌석이 RESERVED로
        // 바뀌는 순간 SOLD_OUT으로 전환한다.
        long remainingAvailable = seatRepository.countByPerformanceIdAndStatus(
                seat.getPerformance().getId(), SeatStatus.AVAILABLE);
        if (remainingAvailable == 0) {
            seat.getPerformance().soldOut();
        }

        Reservation reservation = reservationRepository.save(Reservation.create(user, seat));
        paymentService.createPendingPayment(reservation);

        return ReservationResponse.from(reservation);
    }

    @Transactional(readOnly = true)
    public ReservationResponse getOne(Long id) {
        return ReservationResponse.from(findWithDetails(id));
    }

    @Transactional(readOnly = true)
    public List<ReservationResponse> getMyReservations(Long userId) {
        return reservationRepository.findByUserIdWithDetails(userId)
                .stream()
                .map(ReservationResponse::from)
                .toList();
    }

    @Transactional
    public ReservationResponse cancel(Long id, Long userId) {
        Reservation reservation = findWithDetails(id);

        if (!reservation.isOwnedBy(userId)) {
            throw new CustomException(ErrorCode.RESERVATION_ACCESS_DENIED);
        }

        reservation.cancel();
        Seat seat = reservation.getSeat();
        seat.release();
        if (seat.getPerformance().getStatus() == PerformanceStatus.SOLD_OUT) {
            seat.getPerformance().reopen();
        }
        // 결제 대기(PENDING) 중이던 예매를 사용자가 직접 취소하는 경우 — Payment를 그대로 두면
        // Mock PG의 지연 콜백이 나중에 도착했을 때 reservation.confirm()이 RESERVATION_NOT_PENDING으로
        // 깨진다. 취소 시점에 Payment도 같이 마무리 짓는다.
        paymentService.cancelPendingPaymentIfAny(reservation);

        return ReservationResponse.from(reservation);
    }

    private Reservation findWithDetails(Long id) {
        return reservationRepository.findByIdWithDetails(id)
                .orElseThrow(() -> new CustomException(ErrorCode.RESERVATION_NOT_FOUND));
    }
}

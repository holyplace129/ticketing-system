package com.ticketing.ticketingsystem.reservation.domain;

import com.ticketing.ticketingsystem.common.exception.CustomException;
import com.ticketing.ticketingsystem.common.exception.ErrorCode;
import com.ticketing.ticketingsystem.performance.domain.Performance;
import com.ticketing.ticketingsystem.seat.domain.Seat;
import com.ticketing.ticketingsystem.seat.domain.SeatGrade;
import com.ticketing.ticketingsystem.user.domain.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReservationTest {

    private User user;
    private Seat seat;

    @BeforeEach
    void setUp() {
        user = User.create("test@test.com", "encoded_pw", "테스터");
        ReflectionTestUtils.setField(user, "id", 1L);

        Performance performance = Performance.create(
                "테스트 공연", "설명", "서울",
                LocalDateTime.now().plusDays(30), 100
        );
        seat = Seat.create(performance, "A1", SeatGrade.A, 50000L);
    }

    @Test
    @DisplayName("예매 생성 시 상태는 PENDING(결제 대기)이고 reservedAt이 기록된다")
    void create_statusIsPendingAndReservedAtIsSet() {
        Reservation reservation = Reservation.create(user, seat);

        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.PENDING);
        assertThat(reservation.getReservedAt()).isNotNull();
        assertThat(reservation.getCancelledAt()).isNull();
    }

    @Test
    @DisplayName("confirm() 호출 시 PENDING이면 CONFIRMED로 바뀐다")
    void confirm_whenPending_becomesConfirmed() {
        Reservation reservation = Reservation.create(user, seat);

        reservation.confirm();

        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.CONFIRMED);
    }

    @Test
    @DisplayName("PENDING이 아닌 예매에 confirm()을 호출하면 RESERVATION_NOT_PENDING 예외가 발생한다")
    void confirm_whenNotPending_throwsException() {
        Reservation reservation = Reservation.create(user, seat);
        reservation.confirm();

        assertThatThrownBy(reservation::confirm)
                .isInstanceOf(CustomException.class)
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(ErrorCode.RESERVATION_NOT_PENDING));
    }

    @Test
    @DisplayName("cancel() 호출 시 상태가 CANCELLED로 변경되고 cancelledAt이 기록된다")
    void cancel_statusBecomesCancelledAndCancelledAtIsSet() {
        Reservation reservation = Reservation.create(user, seat);

        reservation.cancel();

        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.CANCELLED);
        assertThat(reservation.getCancelledAt()).isNotNull();
    }

    @Test
    @DisplayName("이미 취소된 예매를 다시 취소하면 RESERVATION_ALREADY_CANCELLED 예외가 발생한다")
    void cancel_alreadyCancelled_throwsReservationAlreadyCancelledException() {
        Reservation reservation = Reservation.create(user, seat);
        reservation.cancel();

        assertThatThrownBy(reservation::cancel)
                .isInstanceOf(CustomException.class)
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(ErrorCode.RESERVATION_ALREADY_CANCELLED));
    }

    @Test
    @DisplayName("isOwnedBy는 예매 소유자 ID와 일치할 때 true를 반환한다")
    void isOwnedBy_sameUserId_returnsTrue() {
        Reservation reservation = Reservation.create(user, seat);

        assertThat(reservation.isOwnedBy(1L)).isTrue();
    }

    @Test
    @DisplayName("isOwnedBy는 다른 사용자 ID이면 false를 반환한다")
    void isOwnedBy_differentUserId_returnsFalse() {
        Reservation reservation = Reservation.create(user, seat);

        assertThat(reservation.isOwnedBy(999L)).isFalse();
    }
}

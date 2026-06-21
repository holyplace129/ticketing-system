package com.ticketing.ticketingsystem.seat.domain;

import com.ticketing.ticketingsystem.common.exception.CustomException;
import com.ticketing.ticketingsystem.common.exception.ErrorCode;
import com.ticketing.ticketingsystem.performance.domain.Performance;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SeatTest {

    private Performance performance;

    @BeforeEach
    void setUp() {
        performance = Performance.create(
                "테스트 공연", "설명", "서울",
                LocalDateTime.now().plusDays(30), 100
        );
    }

    @Test
    @DisplayName("좌석 생성 시 초기 상태는 AVAILABLE이다")
    void create_initialStatusIsAvailable() {
        Seat seat = Seat.create(performance, "A1", SeatGrade.A, 50000L);

        assertThat(seat.getSeatNumber()).isEqualTo("A1");
        assertThat(seat.getGrade()).isEqualTo(SeatGrade.A);
        assertThat(seat.getPrice()).isEqualTo(50000L);
        assertThat(seat.getStatus()).isEqualTo(SeatStatus.AVAILABLE);
    }

    @Test
    @DisplayName("reserve() 호출 시 상태가 RESERVED로 변경된다")
    void reserve_statusBecomesReserved() {
        Seat seat = Seat.create(performance, "A1", SeatGrade.A, 50000L);

        seat.reserve();

        assertThat(seat.getStatus()).isEqualTo(SeatStatus.RESERVED);
    }

    @Test
    @DisplayName("이미 예약된 좌석을 다시 예약하면 SEAT_ALREADY_RESERVED 예외가 발생한다")
    void reserve_alreadyReserved_throwsSeatAlreadyReservedException() {
        Seat seat = Seat.create(performance, "A1", SeatGrade.A, 50000L);
        seat.reserve();

        assertThatThrownBy(seat::reserve)
                .isInstanceOf(CustomException.class)
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(ErrorCode.SEAT_ALREADY_RESERVED));
    }

    @Test
    @DisplayName("release() 호출 시 상태가 AVAILABLE로 복구된다")
    void release_reservedSeat_statusRestoresToAvailable() {
        Seat seat = Seat.create(performance, "A1", SeatGrade.A, 50000L);
        seat.reserve();

        seat.release();

        assertThat(seat.getStatus()).isEqualTo(SeatStatus.AVAILABLE);
    }
}

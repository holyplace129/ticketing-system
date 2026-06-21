package com.ticketing.ticketingsystem.performance.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class PerformanceTest {

    private static final LocalDateTime FUTURE_DATE = LocalDateTime.of(2027, 6, 1, 18, 0);

    private Performance createPerformance() {
        return Performance.create("BTS 월드투어", "공연 설명", "잠실 올림픽 경기장", FUTURE_DATE, 100);
    }

    @Test
    @DisplayName("공연 생성 시 초기 상태는 ON_SALE이다")
    void create_initialStatusIsOnSale() {
        Performance p = createPerformance();

        assertThat(p.getName()).isEqualTo("BTS 월드투어");
        assertThat(p.getVenue()).isEqualTo("잠실 올림픽 경기장");
        assertThat(p.getTotalSeats()).isEqualTo(100);
        assertThat(p.getStatus()).isEqualTo(PerformanceStatus.ON_SALE);
    }

    @Test
    @DisplayName("update() 호출 시 이름·장소·날짜·설명이 변경된다")
    void update_changesAllFields() {
        Performance p = createPerformance();
        LocalDateTime newDate = LocalDateTime.of(2027, 8, 1, 19, 0);

        p.update("새 공연명", "새 설명", "KSPO DOME", newDate);

        assertThat(p.getName()).isEqualTo("새 공연명");
        assertThat(p.getDescription()).isEqualTo("새 설명");
        assertThat(p.getVenue()).isEqualTo("KSPO DOME");
        assertThat(p.getPerformDate()).isEqualTo(newDate);
    }

    @Test
    @DisplayName("end() 호출 시 상태가 ENDED로 변경된다")
    void end_statusBecomesEnded() {
        Performance p = createPerformance();

        p.end();

        assertThat(p.getStatus()).isEqualTo(PerformanceStatus.ENDED);
    }

    @Test
    @DisplayName("soldOut() 호출 시 상태가 SOLD_OUT으로 변경된다")
    void soldOut_statusBecomesSoldOut() {
        Performance p = createPerformance();

        p.soldOut();

        assertThat(p.getStatus()).isEqualTo(PerformanceStatus.SOLD_OUT);
    }

    @Test
    @DisplayName("reopen() 호출 시 SOLD_OUT에서 ON_SALE로 복구된다")
    void reopen_soldOutStatusRestoresToOnSale() {
        Performance p = createPerformance();
        p.soldOut();

        p.reopen();

        assertThat(p.getStatus()).isEqualTo(PerformanceStatus.ON_SALE);
    }
}

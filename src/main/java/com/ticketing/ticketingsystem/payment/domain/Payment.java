package com.ticketing.ticketingsystem.payment.domain;

import com.ticketing.ticketingsystem.common.entity.BaseEntity;
import com.ticketing.ticketingsystem.reservation.domain.Reservation;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Table(name = "payments")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Payment extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reservation_id", nullable = false, unique = true)
    private Reservation reservation;

    @Column(nullable = false)
    private long amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private PaymentStatus status;

    private LocalDateTime resolvedAt;

    /** 결제는 끝났지만(SUCCESS/FAILED) 예매가 이미 다른 이유로 CANCELLED된 뒤에 도착한 경우. */
    @Column(nullable = false)
    private boolean lateArrival = false;

    /**
     * 멱등 가드(상태 확인 후 변경)는 check-then-act라 동시 웹훅 호출엔 그 자체로는 안전하지 않다.
     * 비관적 락 없이도 두 트랜잭션 중 하나만 커밋되게 만들기 위한 낙관적 락.
     */
    @Version
    private Long version;

    public static Payment create(Reservation reservation, long amount) {
        Payment p = new Payment();
        p.reservation = reservation;
        p.amount = amount;
        p.status = PaymentStatus.PENDING;
        return p;
    }

    public void markSuccess() {
        this.status = PaymentStatus.SUCCESS;
        this.resolvedAt = LocalDateTime.now();
    }

    public void markFailed() {
        this.status = PaymentStatus.FAILED;
        this.resolvedAt = LocalDateTime.now();
    }

    public void markLateArrival() {
        this.lateArrival = true;
    }
}

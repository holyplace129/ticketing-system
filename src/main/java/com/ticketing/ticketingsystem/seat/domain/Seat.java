package com.ticketing.ticketingsystem.seat.domain;

import com.ticketing.ticketingsystem.common.entity.BaseEntity;
import com.ticketing.ticketingsystem.common.exception.CustomException;
import com.ticketing.ticketingsystem.common.exception.ErrorCode;
import com.ticketing.ticketingsystem.performance.domain.Performance;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(
        name = "seats",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_seat_performance_number",
                columnNames = {"performance_id", "seat_number"}
        )
)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Seat extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "performance_id", nullable = false)
    private Performance performance;

    @Column(nullable = false, length = 20)
    private String seatNumber;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 5)
    private SeatGrade grade;

    @Column(nullable = false)
    private long price;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private SeatStatus status;

    public static Seat create(Performance performance, String seatNumber, SeatGrade grade, long price) {
        Seat seat = new Seat();
        seat.performance = performance;
        seat.seatNumber = seatNumber;
        seat.grade = grade;
        seat.price = price;
        seat.status = SeatStatus.AVAILABLE;
        return seat;
    }

    public void reserve() {
        if (this.status == SeatStatus.RESERVED) {
            throw new CustomException(ErrorCode.SEAT_ALREADY_RESERVED);
        }
        this.status = SeatStatus.RESERVED;
    }

    public void release() {
        this.status = SeatStatus.AVAILABLE;
    }
}

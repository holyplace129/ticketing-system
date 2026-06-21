package com.ticketing.ticketingsystem.performance.domain;

import com.ticketing.ticketingsystem.common.entity.BaseEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Table(name = "performances")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Performance extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(nullable = false, length = 200)
    private String venue;

    @Column(nullable = false)
    private LocalDateTime performDate;

    @Column(nullable = false)
    private int totalSeats;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private PerformanceStatus status;

    public static Performance create(String name, String description, String venue,
                                     LocalDateTime performDate, int totalSeats) {
        Performance p = new Performance();
        p.name = name;
        p.description = description;
        p.venue = venue;
        p.performDate = performDate;
        p.totalSeats = totalSeats;
        p.status = PerformanceStatus.ON_SALE;
        return p;
    }

    public void update(String name, String description, String venue, LocalDateTime performDate) {
        this.name = name;
        this.description = description;
        this.venue = venue;
        this.performDate = performDate;
    }

    public void end() {
        this.status = PerformanceStatus.ENDED;
    }

    public void soldOut() {
        this.status = PerformanceStatus.SOLD_OUT;
    }

    public void reopen() {
        this.status = PerformanceStatus.ON_SALE;
    }
}

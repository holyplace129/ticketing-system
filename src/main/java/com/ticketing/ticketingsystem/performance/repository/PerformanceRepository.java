package com.ticketing.ticketingsystem.performance.repository;

import com.ticketing.ticketingsystem.performance.domain.Performance;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PerformanceRepository extends JpaRepository<Performance, Long> {
}

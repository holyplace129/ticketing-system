package com.ticketing.ticketingsystem.common.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration
@EnableScheduling
public class SchedulingConfig {

    /**
     * 기본 TaskScheduler(풀 크기 1)는 Mock 결제 콜백이 몰릴 때(부하 테스트 등) 직렬로 밀린다.
     * 풀을 넉넉히 잡아 동시에 예약된 지연 작업들이 실제 지연 시간대로 실행되게 한다.
     */
    @Bean
    public TaskScheduler taskScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(20);
        scheduler.setThreadNamePrefix("mock-pg-");
        scheduler.initialize();
        return scheduler;
    }
}

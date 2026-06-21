package com.ticketing.ticketingsystem.reservation;

import com.ticketing.ticketingsystem.payment.repository.PaymentRepository;
import com.ticketing.ticketingsystem.performance.domain.Performance;
import com.ticketing.ticketingsystem.performance.repository.PerformanceRepository;
import com.ticketing.ticketingsystem.queue.service.WaitingQueueService;
import com.ticketing.ticketingsystem.reservation.domain.ReservationStatus;
import com.ticketing.ticketingsystem.reservation.dto.request.CreateReservationRequest;
import com.ticketing.ticketingsystem.reservation.repository.ReservationRepository;
import com.ticketing.ticketingsystem.reservation.service.ReservationFacade;
import com.ticketing.ticketingsystem.seat.domain.Seat;
import com.ticketing.ticketingsystem.seat.domain.SeatGrade;
import com.ticketing.ticketingsystem.seat.repository.SeatRepository;
import com.ticketing.ticketingsystem.seat.service.SeatHoldService;
import com.ticketing.ticketingsystem.user.domain.User;
import com.ticketing.ticketingsystem.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Testcontainers
@TestPropertySource(properties = "queue.max-active-users=100")
class ReservationConcurrencyTest {

    @Container
    @ServiceConnection
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine")
            .withExposedPorts(6379);

    @Autowired private ReservationFacade    reservationFacade;
    @Autowired private WaitingQueueService  waitingQueueService;
    @Autowired private SeatHoldService      seatHoldService;
    @Autowired private StringRedisTemplate  redisTemplate;
    @Autowired private UserRepository       userRepository;
    @Autowired private PerformanceRepository performanceRepository;
    @Autowired private SeatRepository       seatRepository;
    @Autowired private ReservationRepository reservationRepository;
    @Autowired private PaymentRepository     paymentRepository;

    private Long performanceId;
    private Long seatId;
    private final List<Long> userIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        paymentRepository.deleteAll();
        reservationRepository.deleteAll();
        seatRepository.deleteAll();
        performanceRepository.deleteAll();
        userRepository.deleteAll();
        userIds.clear();

        Set<String> keys = redisTemplate.keys("queue:*");
        if (keys != null && !keys.isEmpty()) redisTemplate.delete(keys);
        Set<String> holdKeys = redisTemplate.keys("seat:hold:*");
        if (holdKeys != null && !holdKeys.isEmpty()) redisTemplate.delete(holdKeys);

        Performance performance = Performance.create(
                "동시성 테스트 공연", "설명", "테스트 장소",
                LocalDateTime.now().plusDays(30), 1
        );
        performanceRepository.save(performance);
        performanceId = performance.getId();

        Seat seat = Seat.create(performance, "A1", SeatGrade.A, 10000L);
        seatRepository.save(seat);
        seatId = seat.getId();

        for (int i = 0; i < 100; i++) {
            User user = User.create("user" + i + "@test.com", "encoded_password", "유저" + i);
            userRepository.save(user);
            userIds.add(user.getId());
        }

        // MAX=100, 유저 100명 → 전원 rank 0~99 < MAX → 모두 pass token 발급
        for (Long userId : userIds) {
            waitingQueueService.enter(performanceId, userId);
        }

        // hold는 1개 좌석에 1명만 가능 → 첫 번째 유저만 hold 획득
        // 나머지 99명은 validateHold에서 실패, 1명만 분산락까지 진입
        seatHoldService.acquire(performanceId, seatId, userIds.get(0));
    }

    @Test
    @DisplayName("Redis 분산락 적용 후 동시에 100명이 같은 좌석 예매 시 1건만 생성됨")
    void 분산락_적용_동시_100명_예매_정합성_보장() throws InterruptedException {
        int threadCount = 100;
        ExecutorService executorService = Executors.newFixedThreadPool(32);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch endLatch   = new CountDownLatch(threadCount);

        for (int i = 0; i < threadCount; i++) {
            final Long userId = userIds.get(i);
            executorService.submit(() -> {
                try {
                    startLatch.await();
                    CreateReservationRequest request = new CreateReservationRequest();
                    ReflectionTestUtils.setField(request, "performanceId", performanceId);
                    ReflectionTestUtils.setField(request, "seatId", seatId);
                    reservationFacade.create(userId, request);
                } catch (Exception ignored) {
                } finally {
                    endLatch.countDown();
                }
            });
        }

        startLatch.countDown();
        endLatch.await();
        executorService.shutdown();

        // 결제는 비동기(Mock PG가 2~5초 뒤 콜백)라, 스레드들이 다 끝난 시점엔 아직 PENDING이다.
        // 여기서 보장하고 싶은 건 "분산락이 중복 생성을 막았는가"이지 결제 결과가 아니므로 PENDING으로 센다.
        long count = reservationRepository.countBySeatIdAndStatus(
                seatId, ReservationStatus.PENDING);

        System.out.println("====================================");
        System.out.println("예약 건수 : " + count + "건 (1이어야 함, 상태는 PENDING)");
        System.out.println("분산락 동작 : " + (count == 1 ? "정상" : "비정상 ← 버그"));
        System.out.println("====================================");

        assertThat(count).isEqualTo(1);
    }
}

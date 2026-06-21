package com.ticketing.ticketingsystem.payment;

import com.ticketing.ticketingsystem.payment.domain.Payment;
import com.ticketing.ticketingsystem.payment.domain.PaymentResult;
import com.ticketing.ticketingsystem.payment.domain.PaymentStatus;
import com.ticketing.ticketingsystem.payment.repository.PaymentRepository;
import com.ticketing.ticketingsystem.payment.scheduler.PaymentTimeoutScheduler;
import com.ticketing.ticketingsystem.payment.service.PaymentService;
import com.ticketing.ticketingsystem.performance.domain.Performance;
import com.ticketing.ticketingsystem.performance.repository.PerformanceRepository;
import com.ticketing.ticketingsystem.queue.service.WaitingQueueService;
import com.ticketing.ticketingsystem.reservation.domain.Reservation;
import com.ticketing.ticketingsystem.reservation.domain.ReservationStatus;
import com.ticketing.ticketingsystem.reservation.dto.request.CreateReservationRequest;
import com.ticketing.ticketingsystem.reservation.dto.response.ReservationResponse;
import com.ticketing.ticketingsystem.reservation.repository.ReservationRepository;
import com.ticketing.ticketingsystem.reservation.service.ReservationFacade;
import com.ticketing.ticketingsystem.reservation.service.ReservationService;
import com.ticketing.ticketingsystem.seat.domain.Seat;
import com.ticketing.ticketingsystem.seat.domain.SeatGrade;
import com.ticketing.ticketingsystem.seat.domain.SeatStatus;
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

/**
 * 비동기 결제 Mock의 풀 플로우(대기열→홀드→락→PENDING 예매) + 웹훅 처리 + 타임아웃 스케줄러를
 * 실제 DB/Redis(Testcontainers)로 검증한다. Mock PG의 자동 지연 콜백은 쓰지 않고,
 * paymentService.handleResult()를 직접 호출해서 결과를 즉시·결정적으로 만든다.
 */
@SpringBootTest
@Testcontainers
@TestPropertySource(properties = {"queue.max-active-users=20", "payment.timeout-minutes=10"})
class PaymentIntegrationTest {

    @Container
    @ServiceConnection
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine")
            .withExposedPorts(6379);

    @Autowired private ReservationFacade       reservationFacade;
    @Autowired private ReservationService      reservationService;
    @Autowired private WaitingQueueService     waitingQueueService;
    @Autowired private SeatHoldService         seatHoldService;
    @Autowired private PaymentService          paymentService;
    @Autowired private PaymentTimeoutScheduler paymentTimeoutScheduler;
    @Autowired private StringRedisTemplate     redisTemplate;

    @Autowired private UserRepository        userRepository;
    @Autowired private PerformanceRepository performanceRepository;
    @Autowired private SeatRepository        seatRepository;
    @Autowired private ReservationRepository reservationRepository;
    @Autowired private PaymentRepository     paymentRepository;

    private Long performanceId;
    private final List<Long> seatIds = new ArrayList<>();
    private final List<Long> userIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        paymentRepository.deleteAll();
        reservationRepository.deleteAll();
        seatRepository.deleteAll();
        performanceRepository.deleteAll();
        userRepository.deleteAll();
        seatIds.clear();
        userIds.clear();

        Set<String> keys = redisTemplate.keys("queue:*");
        if (keys != null && !keys.isEmpty()) redisTemplate.delete(keys);
        Set<String> holdKeys = redisTemplate.keys("seat:hold:*");
        if (holdKeys != null && !holdKeys.isEmpty()) redisTemplate.delete(holdKeys);

        Performance performance = Performance.create(
                "결제 테스트 공연", "설명", "테스트 장소", LocalDateTime.now().plusDays(30), 5);
        performanceRepository.save(performance);
        performanceId = performance.getId();

        for (int i = 0; i < 5; i++) {
            Seat seat = seatRepository.save(Seat.create(performance, "A" + i, SeatGrade.A, 10000L));
            seatIds.add(seat.getId());
        }
        for (int i = 0; i < 5; i++) {
            User user = userRepository.save(User.create("pay" + i + "@test.com", "encoded_pw", "결제유저" + i));
            userIds.add(user.getId());
            waitingQueueService.enter(performanceId, user.getId());
        }
    }

    /** 대기열 통과 + 좌석 홀드 + 분산락을 거쳐 실제 PENDING 예매를 하나 만든다. */
    private ReservationResponse reserve(int userIndex, int seatIndex) {
        Long userId = userIds.get(userIndex);
        Long seatId = seatIds.get(seatIndex);
        seatHoldService.acquire(performanceId, seatId, userId);

        CreateReservationRequest request = new CreateReservationRequest();
        ReflectionTestUtils.setField(request, "performanceId", performanceId);
        ReflectionTestUtils.setField(request, "seatId", seatId);
        return reservationFacade.create(userId, request);
    }

    @Test
    @DisplayName("예매 생성 직후 상태는 PENDING이고, SUCCESS 웹훅을 받으면 CONFIRMED가 된다")
    void fullFlow_success_confirmsReservation() {
        ReservationResponse response = reserve(0, 0);
        assertThat(response.getStatus()).isEqualTo(ReservationStatus.PENDING.name());

        Payment payment = paymentRepository.findByReservationId(response.getId()).orElseThrow();
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.PENDING);

        paymentService.handleResult(payment.getId(), PaymentResult.SUCCESS);

        Reservation reservation = reservationRepository.findById(response.getId()).orElseThrow();
        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(seatRepository.findById(seatIds.get(0)).orElseThrow().getStatus())
                .isEqualTo(SeatStatus.RESERVED);
    }

    @Test
    @DisplayName("FAILED 웹훅을 받으면 예매가 취소되고 좌석이 다시 AVAILABLE이 된다")
    void fullFlow_failed_cancelsReservationAndReleasesSeat() {
        ReservationResponse response = reserve(1, 1);
        Payment payment = paymentRepository.findByReservationId(response.getId()).orElseThrow();

        paymentService.handleResult(payment.getId(), PaymentResult.FAILED);

        assertThat(reservationRepository.findById(response.getId()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.CANCELLED);
        assertThat(seatRepository.findById(seatIds.get(1)).orElseThrow().getStatus())
                .isEqualTo(SeatStatus.AVAILABLE);
    }

    @Test
    @DisplayName("같은 웹훅이 두 번 와도(중복) 상태는 한 번만 적용된다")
    void duplicateWebhook_isIdempotent() {
        ReservationResponse response = reserve(2, 2);
        Payment payment = paymentRepository.findByReservationId(response.getId()).orElseThrow();

        paymentService.handleResult(payment.getId(), PaymentResult.SUCCESS);
        paymentService.handleResult(payment.getId(), PaymentResult.SUCCESS); // 중복

        assertThat(reservationRepository.findById(response.getId()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.CONFIRMED);
    }

    @Test
    @DisplayName("타임아웃 스케줄러가 정리한 뒤 늦게 도착한 SUCCESS는 되돌리지 않고 lateArrival만 표시한다")
    void lateSuccessAfterSchedulerExpiry_doesNotRevert() {
        ReservationResponse response = reserve(3, 3);

        // 결제 대기 시작 시각을 타임아웃(10분)보다 더 과거로 되돌려서 "오래 기다린 예매"를 흉내낸다.
        Reservation reservation = reservationRepository.findById(response.getId()).orElseThrow();
        ReflectionTestUtils.setField(reservation, "reservedAt", LocalDateTime.now().minusMinutes(20));
        reservationRepository.save(reservation);

        paymentTimeoutScheduler.expireStalePendingReservations();

        assertThat(reservationRepository.findById(response.getId()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.CANCELLED);
        assertThat(seatRepository.findById(seatIds.get(3)).orElseThrow().getStatus())
                .isEqualTo(SeatStatus.AVAILABLE);

        Payment payment = paymentRepository.findByReservationId(response.getId()).orElseThrow();
        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.FAILED);

        // 늦게 도착한 SUCCESS — 좌석이 이미 풀렸으니 되돌리지 않는다
        paymentService.handleResult(payment.getId(), PaymentResult.SUCCESS);

        assertThat(reservationRepository.findById(response.getId()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.CANCELLED);
        assertThat(paymentRepository.findById(payment.getId()).orElseThrow().isLateArrival()).isTrue();
    }

    @Test
    @DisplayName("결제 대기 중 사용자가 직접 취소한 뒤 SUCCESS 콜백이 도착해도 예외 없이 lateArrival로 처리된다")
    void userCancelsWhilePending_thenLateSuccessArrives_doesNotThrow() {
        ReservationResponse response = reserve(0, 0);
        Long userId = userIds.get(0);
        Payment payment = paymentRepository.findByReservationId(response.getId()).orElseThrow();

        // 실제 사용자 취소 경로(ReservationService.cancel) — Mock PG 콜백이 도착하기 전에 먼저 취소
        reservationService.cancel(response.getId(), userId);

        // 취소 시점에 Payment도 같이 마무리되는지
        assertThat(paymentRepository.findById(payment.getId()).orElseThrow().getStatus())
                .isEqualTo(PaymentStatus.FAILED);

        // 그 뒤에 도착하는 SUCCESS 콜백 — 예외 없이 처리되고 늦은 도착으로만 표시돼야 한다
        paymentService.handleResult(payment.getId(), PaymentResult.SUCCESS);

        assertThat(reservationRepository.findById(response.getId()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.CANCELLED);
        assertThat(seatRepository.findById(seatIds.get(0)).orElseThrow().getStatus())
                .isEqualTo(SeatStatus.AVAILABLE);
        assertThat(paymentRepository.findById(payment.getId()).orElseThrow().isLateArrival()).isTrue();
    }

    @Test
    @DisplayName("같은 결제에 SUCCESS/FAILED가 동시에 도착해도 한쪽만 반영되고 상태가 일관된다")
    void concurrentWebhook_onlyOneResultWinsAndStateStaysConsistent() throws InterruptedException {
        ReservationResponse response = reserve(4, 4);
        Long paymentId = paymentRepository.findByReservationId(response.getId()).orElseThrow().getId();

        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch endLatch = new CountDownLatch(2);
        ExecutorService executor = Executors.newFixedThreadPool(2);

        executor.submit(() -> {
            try {
                startLatch.await();
                paymentService.handleResult(paymentId, PaymentResult.SUCCESS);
            } catch (Exception ignored) {
            } finally {
                endLatch.countDown();
            }
        });
        executor.submit(() -> {
            try {
                startLatch.await();
                paymentService.handleResult(paymentId, PaymentResult.FAILED);
            } catch (Exception ignored) {
            } finally {
                endLatch.countDown();
            }
        });

        startLatch.countDown();
        endLatch.await();
        executor.shutdown();

        Reservation reservation = reservationRepository.findById(response.getId()).orElseThrow();
        Payment payment = paymentRepository.findById(paymentId).orElseThrow();
        Seat seat = seatRepository.findById(seatIds.get(4)).orElseThrow();

        // 둘 중 하나의 결과로 깔끔하게 끝나야 하고, Payment/Reservation/Seat 세 상태가 서로 어긋나면 안 된다.
        if (reservation.getStatus() == ReservationStatus.CONFIRMED) {
            assertThat(payment.getStatus()).isEqualTo(PaymentStatus.SUCCESS);
            assertThat(seat.getStatus()).isEqualTo(SeatStatus.RESERVED);
        } else {
            assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.CANCELLED);
            assertThat(payment.getStatus()).isEqualTo(PaymentStatus.FAILED);
            assertThat(seat.getStatus()).isEqualTo(SeatStatus.AVAILABLE);
        }
    }
}

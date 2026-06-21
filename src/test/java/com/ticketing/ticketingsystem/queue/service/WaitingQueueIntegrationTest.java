package com.ticketing.ticketingsystem.queue.service;

import com.ticketing.ticketingsystem.common.exception.CustomException;
import com.ticketing.ticketingsystem.common.exception.ErrorCode;
import com.ticketing.ticketingsystem.payment.domain.PaymentStatus;
import com.ticketing.ticketingsystem.payment.repository.PaymentRepository;
import com.ticketing.ticketingsystem.performance.domain.Performance;
import com.ticketing.ticketingsystem.performance.repository.PerformanceRepository;
import com.ticketing.ticketingsystem.queue.dto.response.QueueStatusResponse;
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
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Testcontainers
@TestPropertySource(properties = "queue.max-active-users=3")
class WaitingQueueIntegrationTest {

    @Container
    @ServiceConnection
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine")
            .withExposedPorts(6379);

    @Autowired private WaitingQueueService waitingQueueService;
    @Autowired private ReservationFacade   reservationFacade;
    @Autowired private SeatHoldService     seatHoldService;
    @Autowired private StringRedisTemplate redisTemplate;

    @Autowired private PerformanceRepository performanceRepository;
    @Autowired private SeatRepository        seatRepository;
    @Autowired private UserRepository        userRepository;
    @Autowired private ReservationRepository reservationRepository;
    @Autowired private PaymentRepository     paymentRepository;

    private static final Long PERFORMANCE_ID = 99L;

    private Performance performance;
    private User        user;
    private Long        seatId;

    @BeforeEach
    void setUp() {
        paymentRepository.deleteAll();
        reservationRepository.deleteAll();
        seatRepository.deleteAll();
        performanceRepository.deleteAll();
        userRepository.deleteAll();

        Set<String> keys = redisTemplate.keys("queue:*");
        if (keys != null && !keys.isEmpty()) redisTemplate.delete(keys);
        Set<String> holdKeys = redisTemplate.keys("seat:hold:*");
        if (holdKeys != null && !holdKeys.isEmpty()) redisTemplate.delete(holdKeys);

        performance = performanceRepository.save(
                Performance.create("테스트 공연", "설명", "서울",
                        LocalDateTime.now().plusDays(30), 10));

        Seat seat = seatRepository.save(
                Seat.create(performance, "A1", SeatGrade.A, 50000L));
        seatId = seat.getId();

        user = userRepository.save(
                User.create("q_test@test.com", "encoded_pw", "큐테스터"));
    }

    // ─── enter / status ──────────────────────────────────────────────────

    @Test
    @DisplayName("MAX(3) 이내 진입 유저는 모두 active=true이고 pass token이 Redis에 존재한다")
    void enter_withinMax_allUsersAreActive() {
        for (long userId = 1; userId <= 3; userId++) {
            QueueStatusResponse result = waitingQueueService.enter(PERFORMANCE_ID, userId);
            assertThat(result.isActive()).isTrue();
            assertThat(redisTemplate.hasKey("queue:pass:" + PERFORMANCE_ID + ":" + userId)).isTrue();
        }
    }

    @Test
    @DisplayName("MAX(3) 초과 진입 유저는 active=false이고 pass token이 발급되지 않는다")
    void enter_beyondMax_isWaitingWithNoPassToken() {
        for (long userId = 1; userId <= 3; userId++) {
            waitingQueueService.enter(PERFORMANCE_ID, userId);
        }

        QueueStatusResponse result = waitingQueueService.enter(PERFORMANCE_ID, 4L);

        assertThat(result.isActive()).isFalse();
        assertThat(result.getRank()).isEqualTo(3L);
        assertThat(result.getEstimatedWaitSeconds()).isPositive();
        assertThat(redisTemplate.hasKey("queue:pass:" + PERFORMANCE_ID + ":4")).isFalse();
    }

    @Test
    @DisplayName("앞 유저가 이탈하면 대기 중이던 유저가 폴링 시 active=true로 승격된다")
    void afterFirstUserLeaves_nextWaitingUserBecomesActive() {
        for (long userId = 1; userId <= 4; userId++) {
            waitingQueueService.enter(PERFORMANCE_ID, userId);
        }
        assertThat(waitingQueueService.getStatus(PERFORMANCE_ID, 4L).isActive()).isFalse();

        waitingQueueService.remove(PERFORMANCE_ID, 1L);

        QueueStatusResponse afterLeave = waitingQueueService.getStatus(PERFORMANCE_ID, 4L);
        assertThat(afterLeave.isActive()).isTrue();
        assertThat(redisTemplate.hasKey("queue:pass:" + PERFORMANCE_ID + ":4")).isTrue();
    }

    @Test
    @DisplayName("큐에 없는 사용자의 상태 조회는 notInQueue를 반환한다")
    void getStatus_notInQueue_returnsNotInQueue() {
        QueueStatusResponse result = waitingQueueService.getStatus(PERFORMANCE_ID, 999L);

        assertThat(result.isActive()).isFalse();
        assertThat(result.getRank()).isNull();
        assertThat(result.getPosition()).isNull();
    }

    // ─── validatePassToken / ReservationFacade gate ──────────────────────

    @Test
    @DisplayName("pass token 없이 예매 API 호출 시 QUEUE_ENTRY_REQUIRED 예외가 발생한다")
    void reservationFacade_withoutPassToken_throwsQueueEntryRequired() {
        CreateReservationRequest request = buildRequest(performance.getId(), seatId);

        assertThatThrownBy(() -> reservationFacade.create(user.getId(), request))
                .isInstanceOf(CustomException.class)
                .satisfies(e -> assertThat(((CustomException) e).getErrorCode())
                        .isEqualTo(ErrorCode.QUEUE_ENTRY_REQUIRED));
    }

    @Test
    @DisplayName("pass token과 hold가 있으면 예매에 성공하고 큐·hold에서 자동으로 제거된다")
    void reservationFacade_withPassToken_succeedsAndRemovesFromQueue() {
        waitingQueueService.enter(performance.getId(), user.getId());
        assertThat(waitingQueueService.getStatus(performance.getId(), user.getId()).isActive()).isTrue();

        // hold 설정 (9.5단계 이후 예매 API는 hold 필수)
        seatHoldService.acquire(performance.getId(), seatId, user.getId());

        CreateReservationRequest request = buildRequest(performance.getId(), seatId);
        var response = reservationFacade.create(user.getId(), request);

        // 예매 성공 후 큐·hold 모두 제거됨
        assertThat(waitingQueueService.getStatus(performance.getId(), user.getId()).getRank()).isNull();
        assertThat(redisTemplate.hasKey("queue:pass:" + performance.getId() + ":" + user.getId())).isFalse();
        assertThat(redisTemplate.hasKey("seat:hold:" + seatId)).isFalse();

        // 결제는 비동기라 즉시 CONFIRMED가 아니라 PENDING + Payment(PENDING)가 같이 생성됨
        assertThat(response.getStatus()).isEqualTo(ReservationStatus.PENDING.name());
        assertThat(paymentRepository.findByReservationId(response.getId()))
                .isPresent()
                .get()
                .extracting("status")
                .isEqualTo(PaymentStatus.PENDING);
    }

    // ─── private ─────────────────────────────────────────────────────────

    private CreateReservationRequest buildRequest(Long performanceId, Long seatId) {
        CreateReservationRequest req = new CreateReservationRequest();
        ReflectionTestUtils.setField(req, "performanceId", performanceId);
        ReflectionTestUtils.setField(req, "seatId", seatId);
        return req;
    }
}

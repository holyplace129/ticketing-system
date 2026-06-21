package com.ticketing.ticketingsystem.reservation.service;

import com.ticketing.ticketingsystem.common.exception.CustomException;
import com.ticketing.ticketingsystem.common.exception.ErrorCode;
import com.ticketing.ticketingsystem.queue.service.WaitingQueueService;
import com.ticketing.ticketingsystem.reservation.dto.request.CreateReservationRequest;
import com.ticketing.ticketingsystem.reservation.dto.response.ReservationResponse;
import com.ticketing.ticketingsystem.seat.service.SeatHoldService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

@Slf4j
@Component
@RequiredArgsConstructor
public class ReservationFacade {

    private final RedissonClient      redissonClient;
    private final ReservationService  reservationService;
    private final WaitingQueueService waitingQueueService;
    private final SeatHoldService     seatHoldService;

    private static final String LOCK_KEY_PREFIX = "seat:lock:";

    public ReservationResponse create(Long userId, CreateReservationRequest request) {
        waitingQueueService.validatePassToken(request.getPerformanceId(), userId);
        seatHoldService.validateHold(request.getSeatId(), request.getPerformanceId(), userId);

        RLock lock = redissonClient.getLock(LOCK_KEY_PREFIX + request.getSeatId());
        ReservationResponse response;
        try {
            boolean acquired = lock.tryLock(5, 3, TimeUnit.SECONDS);
            if (!acquired) {
                throw new CustomException(ErrorCode.LOCK_ACQUISITION_FAILED);
            }
            response = reservationService.create(userId, request);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CustomException(ErrorCode.LOCK_ACQUISITION_FAILED);
        } catch (CustomException e) {
            // 예매 실패 시 hold가 안 풀리던 버그: 이 좌석에 대한 hold는 더 이상 의미가 없는데
            // (SEAT_ALREADY_RESERVED 등) 그대로 두면 TTL(5분)이 끝날 때까지 다른 좌석을 못 고른다.
            // 단, LOCK_ACQUISITION_FAILED는 "지금 혼잡해서 확인을 못 했을 뿐" — 이 유저가 쥔 hold는
            // 여전히 유효하므로 풀지 않고 그대로 재시도할 수 있게 둔다.
            if (e.getErrorCode() != ErrorCode.LOCK_ACQUISITION_FAILED) {
                releaseHoldQuietly(request.getSeatId(), request.getPerformanceId(), userId);
            }
            throw e;
        } finally {
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }

        // 락 해제 후 큐 슬롯 반납 + hold 해제 (SeatHoldService는 remove() 내부에서 처리)
        try {
            waitingQueueService.remove(request.getPerformanceId(), userId);
        } catch (Exception e) {
            log.warn("Queue removal failed after reservation success. userId={}, performanceId={}",
                     userId, request.getPerformanceId(), e);
        }

        return response;
    }

    private void releaseHoldQuietly(Long seatId, Long performanceId, Long userId) {
        try {
            seatHoldService.releaseByKeys(seatId, performanceId, userId);
        } catch (Exception e) {
            log.warn("Seat hold release failed after reservation failure. userId={}, seatId={}",
                    userId, seatId, e);
        }
    }
}

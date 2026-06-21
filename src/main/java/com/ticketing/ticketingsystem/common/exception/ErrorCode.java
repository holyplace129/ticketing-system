package com.ticketing.ticketingsystem.common.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum ErrorCode {

    // User
    EMAIL_ALREADY_EXISTS(409, "이미 사용 중인 이메일입니다."),
    USER_NOT_FOUND(404, "사용자를 찾을 수 없습니다."),
    LOGIN_FAILED(401, "이메일 또는 비밀번호가 올바르지 않습니다."),

    // Performance
    PERFORMANCE_NOT_FOUND(404, "공연을 찾을 수 없습니다."),
    PERFORMANCE_ALREADY_ENDED(409, "이미 종료된 공연입니다."),
    PERFORMANCE_SOLD_OUT(409, "매진된 공연입니다."),

    // Seat
    SEAT_NOT_FOUND(404, "좌석을 찾을 수 없습니다."),
    SEAT_ALREADY_RESERVED(409, "이미 예약된 좌석입니다."),
    SEAT_NOT_ON_HOLD(400, "좌석을 먼저 선택해주세요. (임시 점유 필요)"),
    SEAT_HOLD_EXPIRED(400, "좌석 선택 시간이 만료됐습니다. 다시 선택해주세요."),
    SEAT_HOLD_BY_OTHERS(409, "다른 사용자가 선택 중인 좌석입니다."),
    SEAT_HOLD_ALREADY_EXISTS(409, "이미 선택 중인 좌석이 있습니다. 먼저 해제해주세요."),
    SEAT_HOLD_NOT_FOUND(404, "선택 중인 좌석을 찾을 수 없습니다."),
    SEAT_HOLD_ACCESS_DENIED(403, "본인이 선택한 좌석만 해제할 수 있습니다."),

    // Reservation
    RESERVATION_NOT_FOUND(404, "예매 내역을 찾을 수 없습니다."),
    RESERVATION_ALREADY_CANCELLED(409, "이미 취소된 예매입니다."),
    RESERVATION_ACCESS_DENIED(403, "본인의 예매만 취소할 수 있습니다."),
    RESERVATION_NOT_PENDING(409, "결제 대기 상태의 예매가 아닙니다."),

    // Payment
    PAYMENT_NOT_FOUND(404, "결제 정보를 찾을 수 없습니다."),
    PAYMENT_WEBHOOK_UNAUTHORIZED(401, "유효하지 않은 웹훅 요청입니다."),

    // Queue
    QUEUE_ENTRY_REQUIRED(403, "대기열 통과 후 예매가 가능합니다."),
    NOT_IN_QUEUE(404, "대기열에 등록되어 있지 않습니다."),

    // Lock
    LOCK_ACQUISITION_FAILED(409, "현재 요청이 많습니다. 잠시 후 다시 시도해주세요."),

    // Token
    TOKEN_EXPIRED(401, "토큰이 만료되었습니다."),
    TOKEN_INVALID(401, "유효하지 않은 토큰입니다."),
    REFRESH_TOKEN_NOT_FOUND(401, "Refresh Token을 찾을 수 없습니다."),
    REFRESH_TOKEN_MISMATCH(401, "Refresh Token이 일치하지 않습니다.");

    private final int status;
    private final String message;
}

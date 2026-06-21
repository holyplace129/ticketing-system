package com.ticketing.ticketingsystem.queue.dto.response;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class QueueStatusResponse {

    private final Long rank;
    private final Long position;
    private final boolean active;
    private final Long estimatedWaitSeconds;

    public static QueueStatusResponse notInQueue() {
        return new QueueStatusResponse(null, null, false, null);
    }

    public static QueueStatusResponse of(long rank, int maxActive) {
        boolean active = rank < maxActive;
        Long estimatedWait = active ? null : (rank - maxActive + 1) * 60L;
        return new QueueStatusResponse(rank, rank + 1, active, estimatedWait);
    }
}

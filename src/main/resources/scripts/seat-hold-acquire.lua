-- KEYS[1] = seat:hold:{seatId}
-- KEYS[2] = seat:hold:user:{performanceId}:{userId}
-- ARGV[1] = {performanceId}:{userId}
-- ARGV[2] = {seatId}
-- ARGV[3] = TTL (seconds)
--
-- Returns:
--   1  : success (new hold acquired)
--   2  : already mine (TTL refreshed)
--   0  : held by another user
--  -1  : requester already holds a different seat

local currentHolder = redis.call('GET', KEYS[1])

if currentHolder then
    if currentHolder == ARGV[1] then
        redis.call('EXPIRE', KEYS[1], tonumber(ARGV[3]))
        redis.call('EXPIRE', KEYS[2], tonumber(ARGV[3]))
        return 2
    end
    return 0
end

local userCurrentHold = redis.call('GET', KEYS[2])
if userCurrentHold then
    return -1
end

redis.call('SET', KEYS[1], ARGV[1], 'EX', tonumber(ARGV[3]))
redis.call('SET', KEYS[2], ARGV[2], 'EX', tonumber(ARGV[3]))
return 1

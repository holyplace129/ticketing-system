-- KEYS[1] = seat:hold:{seatId}
-- KEYS[2] = seat:hold:user:{performanceId}:{userId}
-- ARGV[1] = {performanceId}:{userId}
--
-- Returns:
--   1  : success
--   0  : hold exists but belongs to a different user
--  -1  : hold does not exist

local currentHolder = redis.call('GET', KEYS[1])

if not currentHolder then
    return -1
end

if currentHolder ~= ARGV[1] then
    return 0
end

redis.call('DEL', KEYS[1])
redis.call('DEL', KEYS[2])
return 1

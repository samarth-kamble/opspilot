-- Both independent limits are charged in one atomic operation. Blocked requests
-- never extend the fixed window; repair missing TTLs instead of locking forever.
local retry = 0
for i, key in ipairs(KEYS) do
    local count = redis.call('INCR', key)
    if count == 1 or redis.call('PTTL', key) < 0 then
        redis.call('PEXPIRE', key, ARGV[3])
    end
    if count > tonumber(ARGV[i]) then
        retry = math.max(1, retry, redis.call('PTTL', key))
    end
end
return retry

-- A random reservation ties the next fill to this read, with no persistent generation key.
local ttl = redis.call('PTTL', KEYS[1])
if ttl == -2 then
    redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2])
    return ARGV[1]
end
if ttl < 1 or ttl > tonumber(ARGV[4]) or redis.call('STRLEN', KEYS[1]) > tonumber(ARGV[3]) then
    return '#invalid'
end
return redis.call('GET', KEYS[1])

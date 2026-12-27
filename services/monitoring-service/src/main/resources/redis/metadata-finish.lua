if redis.call('GET', KEYS[1]) ~= ARGV[1] then return 0 end
if #ARGV == 1 then return redis.call('DEL', KEYS[1]) end
-- Retain the deadline established before PostgreSQL was read.
redis.call('SET', KEYS[1], ARGV[2], 'KEEPTTL')
return 1

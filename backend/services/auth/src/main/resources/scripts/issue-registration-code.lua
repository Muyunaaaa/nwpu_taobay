-- Reserve before delivery: concurrent senders cannot bypass either limit.
if redis.call('EXISTS', KEYS[2]) == 1 then return 0 end
local count = tonumber(redis.call('GET', KEYS[3]) or '0')
if count >= 10 then return 0 end
redis.call('SET', KEYS[2], '1', 'EX', 60)
redis.call('INCR', KEYS[3])
if count == 0 then redis.call('EXPIRE', KEYS[3], 86400) end
redis.call('HSET', KEYS[1], 'digest', ARGV[1], 'ready', '0', 'attempts', '0')
redis.call('EXPIRE', KEYS[1], 600)
return 1

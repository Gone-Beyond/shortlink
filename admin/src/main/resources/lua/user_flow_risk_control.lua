-- 用户限流计数器 Key
local accessKey = KEYS[1]

-- 时间窗口，单位秒
local timeWindow = tonumber(ARGV[1])

-- 原子自增，返回自增后的访问次数
local currentAccessCount = redis.call('INCR', accessKey)

-- 首次访问时设置过期时间
if currentAccessCount == 1 then
    redis.call('EXPIRE', accessKey, timeWindow)
end

-- 返回当前窗口内的请求次数
return currentAccessCount
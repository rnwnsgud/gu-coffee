-- KEYS
local stockKey          = KEYS[1]  -- STRING: 가용 재고
local expiryZSetKey     = KEYS[2]  -- ZSET:   orderKey -> expireEpochMillis
local reservedQtyKey    = KEYS[3]  -- HASH:   orderKey -> 선점 수량
local reservedUserKey   = KEYS[4]  -- HASH:   orderKey -> principalKey
local dailyUsersSetKey  = KEYS[5]  -- SET:    당일 구매 principalKey 집합

-- ARGV
local orderKey          = ARGV[1]
local principalKey      = ARGV[2]
local reqQty            = tonumber(ARGV[3])
local nowEpochMillis    = ARGV[4]
local expireEpochMillis = ARGV[5]

-- Constants
local DAILY_USERS_TTL_SECONDS  = 172800  -- 48시간
local RESULT_RESERVED          = 1
local RESULT_SOLD_OUT          = 0
local RESULT_ALREADY_PURCHASED = -1
local RESULT_NOT_INITIALIZED   = -2

if redis.call('EXISTS', stockKey) == 0 then
    return RESULT_NOT_INITIALIZED
end

local expiredOrderKeys = redis.call('ZRANGE', expiryZSetKey, '-inf', nowEpochMillis, 'BYSCORE')
for _, expiredOrderKey in ipairs(expiredOrderKeys) do
    local expiredQty = tonumber(redis.call('HGET', reservedQtyKey, expiredOrderKey) or '0')
    local expiredUser = redis.call('HGET', reservedUserKey, expiredOrderKey)
    if expiredQty > 0 then
        redis.call('INCRBY', stockKey, expiredQty)
    end
    redis.call('HDEL', reservedQtyKey, expiredOrderKey)
    redis.call('HDEL', reservedUserKey, expiredOrderKey)
    if expiredUser then
        redis.call('SREM', dailyUsersSetKey, expiredUser)
    end
end
if #expiredOrderKeys > 0 then
    redis.call('ZREMRANGEBYSCORE', expiryZSetKey, '-inf', nowEpochMillis)
end

if redis.call('HEXISTS', reservedQtyKey, orderKey) == 1 then
    return RESULT_RESERVED
end

if redis.call('SISMEMBER', dailyUsersSetKey, principalKey) == 1 then
    return RESULT_ALREADY_PURCHASED
end

local available = tonumber(redis.call('GET', stockKey) or '0')
if available < reqQty then
    return RESULT_SOLD_OUT
end

redis.call('DECRBY', stockKey, reqQty)
redis.call('ZADD', expiryZSetKey, expireEpochMillis, orderKey)
redis.call('HSET', reservedQtyKey, orderKey, reqQty)
redis.call('HSET', reservedUserKey, orderKey, principalKey)
redis.call('SADD', dailyUsersSetKey, principalKey)
if redis.call('TTL', dailyUsersSetKey) < 0 then
    redis.call('EXPIRE', dailyUsersSetKey, DAILY_USERS_TTL_SECONDS)
end
return RESULT_RESERVED

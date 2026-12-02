-- KEYS
local stockKey          = KEYS[1]  -- STRING: 가용 재고
local expiryZSetKey     = KEYS[2]  -- ZSET:   orderKey -> expireEpochMillis
local reservedQtyKey    = KEYS[3]  -- HASH:   orderKey -> 선점 수량
local reservedUserKey   = KEYS[4]  -- HASH:   orderKey -> principalKey
local dailyUsersSetKey  = KEYS[5]  -- SET:    당일 구매 principalKey 집합

-- ARGV
local orderKey          = ARGV[1]
local nowEpochMillis    = tonumber(ARGV[2])

-- Constants
local RESULT_CONFIRMED  = 1
local RESULT_EXPIRED    = 0

local expireAt = redis.call('ZSCORE', expiryZSetKey, orderKey)
if not expireAt then
    return RESULT_EXPIRED
end

if tonumber(expireAt) <= nowEpochMillis then
    local expiredQty = tonumber(redis.call('HGET', reservedQtyKey, orderKey) or '0')
    local expiredUser = redis.call('HGET', reservedUserKey, orderKey)
    if expiredQty > 0 then
        redis.call('INCRBY', stockKey, expiredQty)
    end
    redis.call('ZREM', expiryZSetKey, orderKey)
    redis.call('HDEL', reservedQtyKey, orderKey)
    redis.call('HDEL', reservedUserKey, orderKey)
    if expiredUser then
        redis.call('SREM', dailyUsersSetKey, expiredUser)
    end
    return RESULT_EXPIRED
end

redis.call('ZREM', expiryZSetKey, orderKey)
redis.call('HDEL', reservedQtyKey, orderKey)
redis.call('HDEL', reservedUserKey, orderKey)
return RESULT_CONFIRMED

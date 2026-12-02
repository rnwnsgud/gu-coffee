-- KEYS
local stockKey          = KEYS[1]  -- STRING: 가용 재고
local expiryZSetKey     = KEYS[2]  -- ZSET:   orderKey -> expireEpochMillis
local reservedQtyKey    = KEYS[3]  -- HASH:   orderKey -> 선점 수량
local reservedUserKey   = KEYS[4]  -- HASH:   orderKey -> principalKey
local dailyUsersSetKey  = KEYS[5]  -- SET:    당일 구매 principalKey 집합

-- ARGV
local orderKey          = ARGV[1]
local principalKey      = ARGV[2]
local releaseQty        = tonumber(ARGV[3])

-- Constants
local RESULT_RELEASED   = 1
local RESULT_NOT_FOUND  = 0

local reservedQty = tonumber(redis.call('HGET', reservedQtyKey, orderKey) or '0')
if reservedQty > 0 then
    redis.call('INCRBY', stockKey, reservedQty)
    redis.call('ZREM', expiryZSetKey, orderKey)
    redis.call('HDEL', reservedQtyKey, orderKey)
    redis.call('HDEL', reservedUserKey, orderKey)
    redis.call('SREM', dailyUsersSetKey, principalKey)
    return RESULT_RELEASED
end

local removedUser = redis.call('SREM', dailyUsersSetKey, principalKey)
if removedUser == 1 then
    redis.call('INCRBY', stockKey, releaseQty)
    return RESULT_RELEASED
end
return RESULT_NOT_FOUND

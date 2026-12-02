-- KEYS
local stockKey          = KEYS[1]  -- STRING: 가용 재고
local expiryZSetKey     = KEYS[2]  -- ZSET:   orderKey -> expireEpochMillis
local reservedQtyKey    = KEYS[3]  -- HASH:   orderKey -> 선점 수량
local reservedUserKey   = KEYS[4]  -- HASH:   orderKey -> principalKey
local dailyUsersSetKey  = KEYS[5]  -- SET:    당일 구매 principalKey 집합

-- ARGV
local nowEpochMillis    = ARGV[1]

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
return tonumber(redis.call('GET', stockKey) or '0')

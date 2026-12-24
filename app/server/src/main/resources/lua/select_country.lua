-- API-GAM-003: 국가 선택 및 재선택
-- KEYS[1]: game:{gameId}:state
-- KEYS[2]: game:{gameId}:countries
-- KEYS[3]: game:{gameId}:players
-- ARGV[1]: userId
-- ARGV[2]: countryId

local userId = ARGV[1]
local targetCountryId = ARGV[2]

-- 게임 존재 여부 확인
local gameStatus = redis.call('HGET', KEYS[1], 'status')

if not gameStatus then
    return 'GAME_NOT_FOUND'
end

-- 종료된 게임에서는 국가를 선택할 수 없음
if gameStatus == 'ENDED' then
    return 'GAME_ALREADY_FINISHED'
end

-- 선택하려는 국가의 존재 및 생존 여부 확인
local targetStatus = redis.call('HGET', KEYS[2], targetCountryId)

if not targetStatus then
    return 'COUNTRY_NOT_FOUND'
end

if targetStatus ~= 'ALIVE' then
    return 'COUNTRY_NOT_ALIVE'
end

-- 사용자의 기존 국가 확인
local currentCountryId = redis.call('HGET', KEYS[3], userId)

if currentCountryId and currentCountryId ~= targetCountryId then
    local currentStatus = redis.call('HGET', KEYS[2], currentCountryId)

    -- 기존 국가가 생존 중이면 다른 국가로 변경할 수 없음
    if currentStatus == 'ALIVE' then
        return 'COUNTRY_ALREADY_SELECTED'
    end

    -- 기존 국가가 멸망한 경우에만 재선택 허용
    if currentStatus ~= 'ELIMINATED' then
        return 'SHARED_STATE_UNAVAILABLE'
    end
end

-- 사용자와 국가의 소속 관계 저장
redis.call('HSET', KEYS[3], userId, targetCountryId)

-- Redis 서버 시간을 밀리초 단위로 반환
local now = redis.call('TIME')
local selectedAt = (tonumber(now[1]) * 1000)
    + math.floor(tonumber(now[2]) / 1000)

return 'OK:' .. tostring(selectedAt)

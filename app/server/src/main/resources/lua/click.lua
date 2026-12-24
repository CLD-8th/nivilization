-- API-GAM-006: 타일 클릭. 캐시 키 설계 5.1의 1~14단계를 한 번에 처리한다.
-- 시각은 Redis TIME을 쓴다 (앱 시계 금지). 검사(1~8)에 하나라도 실패하면 아무것도 기록하지 않는다.
-- KEYS: [1] req:{requestId}, [2] state, [3] players, [4] countries, [5] territory, [6] timergen,
--       [7] deadline, [8] clicked:{cellId}, [9] contest:{cellId}, [10] changes, [11] events
-- ARGV: [1] userId, [2] cellId("x-y"), [3] timerGeneration, [4] requestId
-- 결과: "OK:acceptedAt:timerEndsAt:timerGeneration:stateVersion" 또는 오류 코드 문자열

local userId = ARGV[1]
local cellId = ARGV[2]
local reqGeneration = tonumber(ARGV[3])
local requestId = ARGV[4]

local t = redis.call('TIME')
local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)

-- 1. 이미 처리한 요청인가 (RK-11). 같은 사용자·칸이면 저장된 결과를, 다르면 거부한다
local saved = redis.call('GET', KEYS[1])
if saved then
  local old = cjson.decode(saved)
  if tostring(old.userId) == userId and old.cellId == cellId then
    return 'OK:' .. string.format('%d:%d:%d:%d', old.acceptedAt, old.timerEndsAt, old.timerGeneration, old.stateVersion)
  end
  return 'IDEMPOTENCY_KEY_REUSED'
end

-- 2. 게임 상태
local status = redis.call('HGET', KEYS[2], 'status')
if not status then return 'GAME_NOT_FOUND' end
if status == 'READY' then return 'GAME_NOT_STARTED' end
if status == 'ENDED' then return 'GAME_ALREADY_FINISHED' end
if status ~= 'RUNNING' then return 'SHARED_STATE_UNAVAILABLE' end

-- 3. 소속 국가
local country = redis.call('HGET', KEYS[3], userId)
if not country then return 'NO_COUNTRY_MEMBERSHIP' end

-- 4. 국가 생존
if redis.call('HGET', KEYS[4], country) ~= 'ALIVE' then return 'COUNTRY_NOT_ALIVE' end

-- 5. 인접 확인. 이 칸이 우리 국가 소유이거나 상하좌우 칸 중 하나가 우리 국가 소유 (대각선 제외)
-- 인접 칸 계산은 이 함수 한 곳에만 둔다. 지금은 격자라 지도 안인지로 판단하고,
-- 비정형 지도가 되면 "그 칸이 판에 존재하는가"로 이 함수만 바꾼다 (ADR-009)
local function parse(id)
  local x, y = string.match(id, '^(%d+)-(%d+)$')
  return tonumber(x), tonumber(y)
end
local width = tonumber(redis.call('HGET', KEYS[2], 'width'))
local height = tonumber(redis.call('HGET', KEYS[2], 'height'))
local function inMap(x, y)
  return x >= 0 and y >= 0 and x < width and y < height
end
local x, y = parse(cellId)
if not x or not inMap(x, y) then return 'TILE_NOT_FOUND' end

local owners = { redis.call('HGET', KEYS[5], cellId) }
local adjacent = owners[1] == country
if not adjacent then
  local around = { { x - 1, y }, { x + 1, y }, { x, y - 1 }, { x, y + 1 } }
  for _, p in ipairs(around) do
    if inMap(p[1], p[2]) and redis.call('HGET', KEYS[5], p[1] .. '-' .. p[2]) == country then
      adjacent = true
      break
    end
  end
end
if not adjacent then return 'CELL_NOT_ADJACENT' end

-- 6. 타이머 세대. 값이 없으면 0
local generation = tonumber(redis.call('HGET', KEYS[6], cellId) or '0')
if generation ~= reqGeneration then return 'STALE_TIMER_GENERATION' end

-- 7. 타이머가 이미 끝났는가 (판정 대기 중)
local deadline = redis.call('ZSCORE', KEYS[7], cellId)
if deadline and tonumber(deadline) <= now then return 'CLICK_AFTER_TIMER_EXPIRED' end

-- 8. 이미 누른 사람인가. 검사 중 마지막이자 첫 기록이다
if redis.call('SADD', KEYS[8], userId) == 0 then return 'CELL_ALREADY_CLICKED' end

-- 9. 경합 상태
local initialTime = tonumber(redis.call('HGET', KEYS[2], 'initialTime'))
local maxTime = tonumber(redis.call('HGET', KEYS[2], 'maxTime'))
redis.call('HSETNX', KEYS[9], 'startedAt', now)
local clicks = redis.call('HINCRBY', KEYS[9], 'clicks', 1)
redis.call('HSET', KEYS[9], 'lastUser', userId, 'lastCountry', country)
redis.call('PEXPIRE', KEYS[9], (maxTime + 60) * 1000)

-- 10. 타이머 시작 또는 연장 (ADR-007)
-- 연장량(초) = K ÷ (T × n). T는 지금까지의 타이머 길이, n은 이 칸을 누른 사람 수(clicks)
-- 종료 시각은 startedAt + maxTime을 넘지 못한다. 연장량은 밀리초로 올린다
local startedAt = tonumber(redis.call('HGET', KEYS[9], 'startedAt'))
local newDeadline
if not deadline then
  newDeadline = now + initialTime * 1000
else
  -- extendK가 없는 판(계수 도입 전에 만든 판)은 연장하지 않는다
  local extendK = tonumber(redis.call('HGET', KEYS[2], 'extendK') or '0')
  local length = (tonumber(deadline) - startedAt) / 1000
  local extension = math.ceil(extendK / (length * clicks) * 1000)
  newDeadline = math.min(tonumber(deadline) + extension, startedAt + maxTime * 1000)
  newDeadline = math.max(newDeadline, tonumber(deadline))
end
redis.call('ZADD', KEYS[7], newDeadline, cellId)

-- 11. 화면 변경 확정
local version = redis.call('HINCRBY', KEYS[2], 'version', 1)

-- 12. 변경분. 클릭용 type은 문서에 정의가 없어 'click'으로 둔다 [제안]
redis.call('ZADD', KEYS[10], version, cjson.encode({
  version = version,
  eventId = version .. '-0',
  type = 'click',
  payload = { cellId = cellId, countryId = country, timerEndsAt = newDeadline, timerGeneration = generation },
  confirmedAt = now,
}))
redis.call('ZREMRANGEBYRANK', KEYS[10], 0, -10001)

-- 13. 클릭은 리플레이용 RDS Stream에 적재하지 않는다.
-- 실시간 동기화용 changes에는 위에서 이미 기록했다.
-- 실제 상태 변화 이벤트는 judge.lua에서 기록한다.

-- 14. 처리 결과 저장 (재전송 응답용, 60초)
local result = cjson.encode({
  userId = tonumber(userId), cellId = cellId, code = 'ACCEPTED', acceptedAt = now,
  timerEndsAt = newDeadline, timerGeneration = generation, stateVersion = version,
})
redis.call('SET', KEYS[1], result, 'EX', 60)

return 'OK:' .. string.format('%d:%d:%d:%d', now, newDeadline, generation, version)

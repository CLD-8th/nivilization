-- 새 판을 만든다 (API-ADM-001). 캐시 키 설계 RK-01, 02, 05, 06, 07을 한 번에 채우고 RUNNING으로 시작한다.
-- 시각은 Redis TIME을 쓴다 (앱 시계 금지).
-- KEYS: [1] state, [2] countries, [3] territory, [4] ownedat, [5..] 국가별 cells (ARGV의 국가 순서와 같음)
-- ARGV: width, height, threshold, initialTime, maxTime, extendK, 이후 국가마다 (countryId, 시작 칸 수, 시작 칸...)
-- 같은 gameId로 재시도해도 이미 시작된 게임 상태를 덮어쓰지 않는다.
local existingStatus = redis.call('HGET', KEYS[1], 'status')
if existingStatus then
  if existingStatus == 'RUNNING' then
    local existingStartedAt = redis.call('HGET', KEYS[1], 'startedAt')
    if not existingStartedAt then
      return redis.error_reply('RUNNING game has no startedAt')
    end
    return tonumber(existingStartedAt)
  end
  return redis.error_reply('game already exists with status ' .. existingStatus)
end

local t = redis.call('TIME')
local now = t[1] * 1000 + math.floor(t[2] / 1000)

local width = tonumber(ARGV[1])
local height = tonumber(ARGV[2])
redis.call('HSET', KEYS[1],
  'status', 'RUNNING',
  'startedAt', now,
  'width', ARGV[1],
  'height', ARGV[2],
  'totalCells', width * height,
  'threshold', ARGV[3],
  'initialTime', ARGV[4],
  'maxTime', ARGV[5],
  'extendK', ARGV[6],
  'winnerCountryId', '',
  'version', 0)

local idx = 7
local country = 0
while idx <= #ARGV do
  country = country + 1
  local countryId = ARGV[idx]
  local count = tonumber(ARGV[idx + 1])
  redis.call('HSET', KEYS[2], countryId, 'ALIVE')
  for i = 1, count do
    local cell = ARGV[idx + 1 + i]
    redis.call('HSET', KEYS[3], cell, countryId)
    redis.call('HSET', KEYS[4], cell, now)
    redis.call('SADD', KEYS[4 + country], cell)
  end
  idx = idx + 2 + count
end

return now

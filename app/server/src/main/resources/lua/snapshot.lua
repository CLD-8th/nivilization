-- API-GAM-004: 스냅샷. 판의 Redis 상태를 한 번에 읽는다.
-- 여러 번에 나눠 읽으면 읽는 도중 클릭이 version을 올려서 앞뒤가 어긋난 지도가 나온다.
-- 그래서 처음부터 다시 읽다가 503을 돌려주던 것을, Lua 한 번으로 읽어 어긋날 수 없게 한다.
-- KEYS: [1] state, [2] countries, [3] territory, [4] timergen, [5] deadline
-- ARGV: [1] cells 키 접두어, [2] contest 키 접두어 (끝에 국가 ID, 칸 ID를 붙이면 실제 키가 된다)
-- 결과: {'GAME_NOT_FOUND'} 또는
--   {'OK', state, countries, cellCounts, territory, timergen, deadlines, lastCountries, serverTime}
--   state, countries, territory, timergen: HGETALL처럼 [필드, 값, 필드, 값, ...]
--   cellCounts: [국가 ID, 점령 칸 수, ...] (countries에 있는 국가마다)
--   deadlines: ZRANGE WITHSCORES처럼 [칸 ID, 마감 시각(ms), ...]
--   lastCountries: [칸 ID, 마지막으로 누른 국가 ID, ...] (마감 시각이 있는 칸 중 값이 있는 것만)
--   serverTime: Redis TIME 기준 밀리초(문자열)
-- cells, contest 키는 국가와 칸에 따라 달라져서 KEYS로 미리 넘길 수 없고 접두어로 만든다.
-- 지금 ElastiCache는 단일 노드(클러스터 모드 아님)라 이렇게 읽어도 동작한다.
-- 클러스터 모드로 바꾸면 이 두 종류의 키도 KEYS로 넘기도록 바꿔야 한다.

local state = redis.call('HGETALL', KEYS[1])
if #state == 0 then return { 'GAME_NOT_FOUND' } end

local countries = redis.call('HGETALL', KEYS[2])
local cellCounts = {}
for i = 1, #countries, 2 do
  cellCounts[#cellCounts + 1] = countries[i]
  cellCounts[#cellCounts + 1] = redis.call('SCARD', ARGV[1] .. countries[i])
end

local territory = redis.call('HGETALL', KEYS[3])
local timergen = redis.call('HGETALL', KEYS[4])
local deadlines = redis.call('ZRANGE', KEYS[5], 0, -1, 'WITHSCORES')

local lastCountries = {}
for i = 1, #deadlines, 2 do
  local last = redis.call('HGET', ARGV[2] .. deadlines[i], 'lastCountry')
  if last then
    lastCountries[#lastCountries + 1] = deadlines[i]
    lastCountries[#lastCountries + 1] = last
  end
end

local t = redis.call('TIME')
local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)

return { 'OK', state, countries, cellCounts, territory, timergen, deadlines, lastCountries,
  string.format('%d', now) }

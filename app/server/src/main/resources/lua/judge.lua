-- 타이머가 끝난 칸 하나를 판정한다. 캐시 키 설계 5.2의 0~12단계와 5.3 연결성(가장 큰 덩어리)을 한 번에 처리한다.
-- 시각은 Redis TIME을 쓴다. 같은 칸을 여러 워커가 불러도 한 번만 판정된다(1단계).
-- KEYS: [1] state, [2] timergen, [3] deadline, [4] contest:{cellId}, [5] clicked:{cellId}, [6] territory,
--       [7] ownedat, [8] countries, [9] fallen, [10] changes, [11] events
-- ARGV: [1] cellId
-- cells:{countryId}와 다른 칸의 contest, clicked는 KEYS[1]에서 접두어(game:{gameId}:)를 떼어 이름을 만든다.
-- 모두 같은 {gameId} 해시 태그라 ACL(~game:*)과 단일 Redis 안에서 안전하다.
-- 변경분의 ID는 값이 숫자여도 문자열이다(계약 examples/API-GAM-005.json)
-- 결과: "OK:<captured|timer_end>:<종료 여부 0|1>" 또는 "SKIP"

local cell = ARGV[1]
local prefix = string.sub(KEYS[1], 1, #KEYS[1] - #'state')
local function cellsKey(country) return prefix .. 'cells:' .. country end
local function contestKey(id) return prefix .. 'contest:' .. id end
local function clickedKey(id) return prefix .. 'clicked:' .. id end

local t = redis.call('TIME')
local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)

-- 0. 게임이 끝났으면 아무것도 바꾸지 않는다
if redis.call('HGET', KEYS[1], 'status') ~= 'RUNNING' then return 'SKIP' end

-- 1. 종료 시각이 아직 미래면(마지막 순간 클릭으로 연장) 끝내고, 값이 없으면 다른 워커가 처리한 것이다
local score = redis.call('ZSCORE', KEYS[3], cell)
if not score or tonumber(score) > now then return 'SKIP' end
redis.call('ZREM', KEYS[3], cell)

-- 2. 타이머가 끝났으므로 세대를 올린다. 여기부터는 어느 경로로 끝나든 변경분을 남긴다
local generation = redis.call('HINCRBY', KEYS[2], cell, 1)

-- 인접 칸 계산은 한 곳에만 둔다(클릭 Lua와 같은 방식). 비정형 지도가 되면 이 부분만 바꾼다 (ADR-009)
local width = tonumber(redis.call('HGET', KEYS[1], 'width'))
local height = tonumber(redis.call('HGET', KEYS[1], 'height'))
local function parse(id)
  local x, y = string.match(id, '^(%d+)-(%d+)$')
  return tonumber(x), tonumber(y)
end
local function neighbors(id)
  local x, y = parse(id)
  local out = {}
  for _, d in ipairs({ { -1, 0 }, { 1, 0 }, { 0, -1 }, { 0, 1 } }) do
    local nx, ny = x + d[1], y + d[2]
    if nx >= 0 and ny >= 0 and nx < width and ny < height then
      out[#out + 1] = nx .. '-' .. ny
    end
  end
  return out
end

local changes = {} -- { type, payload }
local events = {}  -- XADD 인자 목록
local outcome = 'timer_end'
local ended = 0

local contest = KEYS[4]
local clicked = KEYS[5]

repeat
  -- 3. 새 주인 후보. 값이 없으면(안전 TTL 만료) 주인은 그대로 두고 clicked만 지운다
  local winner = redis.call('HGET', contest, 'lastCountry')
  if not winner then
    redis.call('DEL', clicked)
    break
  end

  -- 4. 인접 재확인. 이긴 나라가 이 칸이나 상하좌우 중 한 칸을 지금도 가져야 한다
  local prev = redis.call('HGET', KEYS[6], cell)
  local adjacent = prev == winner
  if not adjacent then
    for _, n in ipairs(neighbors(cell)) do
      if redis.call('HGET', KEYS[6], n) == winner then adjacent = true break end
    end
  end
  if not adjacent then
    redis.call('DEL', contest, clicked)
    break
  end

  -- 5. 이미 그 나라 소유면(방어 성공) 주인을 바꾸지 않고 contest만 지운다. clicked는 남긴다
  if prev == winner then
    redis.call('DEL', contest)
    break
  end

  -- 5~8. 소유권 변경
  redis.call('HSET', KEYS[6], cell, winner)
  redis.call('HSET', KEYS[7], cell, now)
  if prev then redis.call('SREM', cellsKey(prev), cell) end
  redis.call('SADD', cellsKey(winner), cell)
  redis.call('DEL', contest, clicked)
  outcome = 'captured'
  -- Redis의 '없음'은 Lua에서 false라서, 빈 땅이었으면 prevCountry를 아예 빼도록 `prev or nil`을 쓴다
  changes[#changes + 1] = { 'captured', { cellId = cell, countryId = winner, prevCountry = prev or nil, timerGeneration = generation } }
  local ev = { 'type', 'captured', 'countryId', winner }
  if prev then ev[#ev + 1] = 'prevCountry' ev[#ev + 1] = prev end
  for _, v in ipairs({ 'cellId', cell, 'ts', now }) do ev[#ev + 1] = v end
  events[#events + 1] = ev

  -- 연결성(5.3): 이전 주인의 땅이 끊기면 칸 수가 가장 많은 덩어리만 남기고 나머지는 빈 땅이 된다
  if prev then
    local members = redis.call('SMEMBERS', cellsKey(prev))
    local inSet = {}
    for _, m in ipairs(members) do inSet[m] = true end
    local seen, comps = {}, {}
    for _, m in ipairs(members) do
      if not seen[m] then
        local comp, stack = {}, { m }
        seen[m] = true
        while #stack > 0 do
          local c = table.remove(stack)
          comp[#comp + 1] = c
          for _, n in ipairs(neighbors(c)) do
            if inSet[n] and not seen[n] then seen[n] = true stack[#stack + 1] = n end
          end
        end
        comps[#comps + 1] = comp
      end
    end
    if #comps > 1 then
      -- [가정] 칸 수가 같으면 가장 오래 가진 칸이 있는 덩어리를 남기고, 그래도 같으면 cellId가 작은 쪽
      local function info(comp)
        local oldest, smallest = nil, nil
        for _, c in ipairs(comp) do
          local at = tonumber(redis.call('HGET', KEYS[7], c) or '0')
          if not oldest or at < oldest then oldest = at end
          if not smallest or c < smallest then smallest = c end
        end
        return { size = #comp, oldest = oldest, smallest = smallest, cells = comp }
      end
      local infos = {}
      for i, comp in ipairs(comps) do infos[i] = info(comp) end
      table.sort(infos, function(a, b)
        if a.size ~= b.size then return a.size > b.size end
        if a.oldest ~= b.oldest then return a.oldest < b.oldest end
        return a.smallest < b.smallest
      end)
      local released = {}
      for i = 2, #infos do
        for _, c in ipairs(infos[i].cells) do released[#released + 1] = c end
      end
      table.sort(released)
      for _, c in ipairs(released) do
        redis.call('HDEL', KEYS[6], c)
        redis.call('HDEL', KEYS[7], c)
        redis.call('SREM', cellsKey(prev), c)
        -- [가정] 빈 땅이 된 칸의 진행 중이던 경합은 새로 시작한다
        redis.call('ZREM', KEYS[3], c)
        redis.call('DEL', contestKey(c), clickedKey(c))
        local g = redis.call('HINCRBY', KEYS[2], c, 1)
        changes[#changes + 1] = { 'released', { cellId = c, prevCountry = prev, timerGeneration = g } }
        events[#events + 1] = { 'type', 'released', 'prevCountry', prev, 'cellId', c, 'ts', now }
      end
    end

    -- 9. 땅을 모두 잃으면 멸망
    if redis.call('SCARD', cellsKey(prev)) == 0 and redis.call('HGET', KEYS[8], prev) == 'ALIVE' then
      redis.call('HSET', KEYS[8], prev, 'ELIMINATED')
      redis.call('HSET', KEYS[9], prev .. ':killer', winner, prev .. ':fallenAt', now)
      changes[#changes + 1] = { 'fallen', { countryId = prev, killer = winner } }
      events[#events + 1] = { 'type', 'fallen', 'countryId', prev, 'killer', winner, 'ts', now }
    end
  end

  -- 10. 승리 비율에 닿으면 판이 끝난다
  local owned = redis.call('SCARD', cellsKey(winner))
  local total = tonumber(redis.call('HGET', KEYS[1], 'totalCells'))
  local threshold = tonumber(redis.call('HGET', KEYS[1], 'threshold'))
  if owned / total >= threshold - 1e-9 then
    redis.call('HSET', KEYS[1], 'status', 'ENDED', 'winnerCountryId', winner, 'endedAt', now)
    changes[#changes + 1] = { 'game_end', { countryId = winner } }
    events[#events + 1] = { 'type', 'game_end', 'countryId', winner, 'ts', now }
    ended = 1
  end
until true

-- 소유권이 바뀌지 않았으면 타이머만 끝난 것이다
if outcome == 'timer_end' then
  changes[#changes + 1] = { 'timer_end', { cellId = cell, timerGeneration = generation } }
end

-- 11. 화면 변경 확정. 모든 경로에서 실행한다. 한 version에 여러 변경이 있으면 eventId의 순번이 다르다
local version = redis.call('HINCRBY', KEYS[1], 'version', 1)
for i, c in ipairs(changes) do
  redis.call('ZADD', KEYS[10], version, cjson.encode({
    version = version, eventId = version .. '-' .. (i - 1), type = c[1], payload = c[2], confirmedAt = now,
  }))
end
redis.call('ZREMRANGEBYRANK', KEYS[10], 0, -10001)

-- 12. 소유권이 바뀐 경로에서만 RDS 적재 대기열에 남긴다
-- 같은 판정에서 나온 이벤트(점령, 해방, 멸망, 종료)는 같은 version을 갖는다. 리플레이가 이를 한 번에 반영한다
for _, ev in ipairs(events) do
  ev[#ev + 1] = 'version'
  ev[#ev + 1] = version
  redis.call('XADD', KEYS[11], '*', unpack(ev))
end

return 'OK:' .. outcome .. ':' .. ended

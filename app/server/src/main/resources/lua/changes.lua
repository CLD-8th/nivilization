-- API-GAM-005: 마지막으로 받은 version 이후의 변경분을 한 번에 읽는다 (캐시 키 설계 RK-14).
-- 상태 version과 변경분을 같은 순간에 읽어서 화면이 어긋난 목록을 받지 않게 한다.
-- KEYS: [1] state, [2] changes
-- ARGV: [1] sinceVersion
-- 결과: "OK:<data JSON>" 또는 오류 코드 문자열(GAME_NOT_FOUND, SNAPSHOT_REQUIRED)
-- 변경 JSON은 쓸 때 이미 만들어 둔 문자열이라 다시 인코딩하지 않고 이어 붙인다(빈 목록이 []로 나오게 하려는 것이기도 하다).

local version = redis.call('HGET', KEYS[1], 'version')
if not version then return 'GAME_NOT_FOUND' end
version = tonumber(version)
local since = tonumber(ARGV[1])

local t = redis.call('TIME')
local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)

local function data(members)
  return 'OK:{"stateVersion":' .. string.format('%d', version) ..
    ',"serverTime":' .. string.format('%d', now) ..
    ',"changes":[' .. table.concat(members, ',') .. ']}'
end

-- 화면이 서버보다 앞서 있으면(서버 초기화 등) 다시 받아야 한다
if since > version then return 'SNAPSHOT_REQUIRED' end
if since == version then return data({}) end

-- version은 하나 올라갈 때마다 변경이 하나 이상 남으므로 보관 범위에 구멍이 없다.
-- 가장 오래된 변경이 since + 1보다 뒤에 있으면 그 사이가 지워진 것이다(최근 10,000건만 보관)
local first = redis.call('ZRANGE', KEYS[2], 0, 0, 'WITHSCORES')
if #first == 0 or tonumber(first[2]) > since + 1 then return 'SNAPSHOT_REQUIRED' end

-- ZRANGEBYSCORE는 같은 version 안에서 JSON 글자 순서로 돌려주므로 eventId의 순번으로 다시 정렬한다
local items = {}
for _, member in ipairs(redis.call('ZRANGEBYSCORE', KEYS[2], '(' .. since, '+inf')) do
  local change = cjson.decode(member)
  local v, seq = string.match(change.eventId, '^(%d+)%-(%d+)$')
  items[#items + 1] = { member = member, version = tonumber(v), seq = tonumber(seq) }
end
table.sort(items, function(a, b)
  if a.version ~= b.version then return a.version < b.version end
  return a.seq < b.seq
end)
local members = {}
for i, item in ipairs(items) do members[i] = item.member end
return data(members)

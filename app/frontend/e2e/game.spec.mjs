import { test, expect } from '@playwright/test';

const apiPath = (url) => new URL(url).pathname;
const isApi = (url) => apiPath(url).startsWith('/api/v1/');
const endpoint = (response, suffix, status) =>
    isApi(response.url()) && apiPath(response.url()).endsWith(`/${suffix}`) && response.status() === status;
const status = (page) => page.locator('.live-board-status');
const board = (page) => page.locator('.live-board-map .game-board');
const target = (page) => board(page).locator('[data-row="0"][data-col="1"]');

// Start a fresh browser context per test. Do not send gameplay mutations unless the
// isolated development origin is controlled by the MSW worker.
async function boot(page, scenario) {
    await page.goto(`/?scenario=${scenario}`);
    await expect(page.getByRole('button', { name: '게임 시작', exact: true })).toBeVisible();
    await expect.poll(() => page.evaluate(() => navigator.serviceWorker.controller?.scriptURL ?? ''))
        .toMatch(/\/mockServiceWorker\.js(?:\?.*)?$/);
}

async function selectCountry(page, country) {
    await expect(page.locator('.country-grid')).toBeVisible();
    await page.locator('.country-grid').getByText(country, { exact: true }).click();
    await page.getByRole('button', { name: /국가 선택 완료/ }).click();
    await expect(page).toHaveURL(/\/game(?:\?|$)/);
}

async function enter(page, scenario, country = '위') {
    await boot(page, scenario);
    await page.getByRole('button', { name: '게임 시작', exact: true }).click();
    await selectCountry(page, country);
}

async function ready(page) {
    await expect(status(page)).toContainText('연결 정상');
    await expect(board(page).locator('.game-tile')).toHaveCount(361);
}

async function clickResponse(page, expectedStatus) {
    const response = page.waitForResponse((r) => endpoint(r, 'click', expectedStatus));
    await target(page).click();
    return response;
}

async function captured(page) {
    await expect(target(page)).toHaveClass(/game-tile--wei/, { timeout: 18_000 });
    await expect(target(page).locator('.game-tile-timer')).toHaveCount(0);
}

// Attach actual observed API outcomes to every failed test (no cookies or keys).
const logs = new WeakMap();
test.beforeEach(async ({ page }) => {
    const entries = [];
    logs.set(page, entries);
    page.on('response', (r) => {
        if (isApi(r.url())) entries.push({ at: Date.now(), method: r.request().method(), path: apiPath(r.url()), status: r.status() });
    });
    page.on('requestfailed', (r) => {
        if (isApi(r.url())) entries.push({ at: Date.now(), method: r.method(), path: apiPath(r.url()), failure: r.failure()?.errorText });
    });
    page.on('pageerror', (error) => entries.push({ at: Date.now(), pageError: error.message }));
});
test.afterEach(async ({ page }, testInfo) => {
    if (testInfo.status !== testInfo.expectedStatus) {
        await testInfo.attach('api-log', { body: JSON.stringify(logs.get(page), null, 2), contentType: 'application/json' });
    }
});

test('session: reload preserves the selected country', async ({ page }) => {
    await boot(page, 'session-alive');
    await page.getByRole('button', { name: '게임 시작', exact: true }).click();
    await expect(page).toHaveURL(/\/game(?:\?|$)/);
    await ready(page);
    await expect(page.locator('.game-page-identity h1')).toContainText('위');
    const identity = page.waitForResponse((r) => endpoint(r, 'identity', 200));
    await page.reload();
    const body = await (await identity).json();
    expect(body.data.countryId).toBe('1');
    await ready(page);
    await expect(page.locator('.game-page-identity h1')).toContainText('위');
});

test('click: neutral tile becomes owned after server timer expires', async ({ page }) => {
    await enter(page, 'click');
    await ready(page);
    await expect(target(page)).toHaveClass(/game-tile--neutral/);
    await clickResponse(page, 200);
    await expect(target(page).locator('.game-tile-timer')).toBeVisible();
    await captured(page);
});

test('stale generation: recover through changes without snapshot', async ({ page }) => {
    await enter(page, 'clickstale');
    await ready(page);

    const entries = logs.get(page);
    const snapshotsBefore = entries.filter(
        (e) => e.path?.endsWith('/snapshot')
    ).length;

    const rejected = await clickResponse(page, 409);
    expect((await rejected.json()).error.code).toBe('STALE_TIMER_GENERATION');

    const failureIndex = entries.findIndex(
        (e) => e.path?.endsWith('/click') && e.status === 409
    );

    expect(failureIndex).toBeGreaterThanOrEqual(0);

    await expect.poll(() => entries.slice(failureIndex + 1).some(
        (e) => e.path?.endsWith('/changes') && e.status === 200
    )).toBe(true);

    await ready(page);

    expect(entries.filter(
        (e) => e.path?.endsWith('/snapshot')
    ).length).toBe(snapshotsBefore);

    await clickResponse(page, 200);
    await captured(page);
});

test('lost response: retry uses the same key and captures once', async ({ page }) => {
    await enter(page, 'clicklost');
    await ready(page);
    const firstRequest = page.waitForRequest((r) => isApi(r.url()) && apiPath(r.url()).endsWith('/click'));
    await target(page).click();
    const first = await firstRequest;
    await expect(status(page)).toContainText('같은 요청 키로 재시도', { timeout: 5000 });
    const retry = await clickResponse(page, 200);
    const key = await first.headerValue('idempotency-key');
    expect(key).toBeTruthy();
    expect(await retry.request().headerValue('idempotency-key')).toBe(key);
    const receipt = (await retry.json()).data;
    expect(receipt.stateVersion).toBe(2);
    await captured(page);
    await expect(status(page)).toContainText(/v3\b/);
});

test('temporary 503: recover through changes without snapshot', async ({ page }) => {
    await enter(page, 'recover');
    await ready(page);

    const entries = logs.get(page);

    await expect.poll(() => entries.some(
        (e) => e.path?.endsWith('/changes') && e.status === 503
    )).toBe(true);

    const firstFailure = entries.findIndex(
        (e) => e.path?.endsWith('/changes') && e.status === 503
    );

    await expect(page.locator('.live-board-overlay')).toBeVisible();
    await expect(page.locator('.live-board-map')).toHaveAttribute('inert', '');

    await expect.poll(() => entries.slice(firstFailure + 1).some(
        (e) => e.path?.endsWith('/changes') && e.status === 200
    ), { timeout: 30000 }).toBe(true);

    await ready(page);

    expect(entries.slice(firstFailure + 1).some(
        (e) => e.path?.endsWith('/snapshot')
    )).toBe(false);

    await expect(page.locator('.live-board-overlay')).toHaveCount(0);
});

test('persistent 503: backoff grows and manual retry cannot bypass it', async ({ page }) => {
    await enter(page, '503');

    const entries = logs.get(page);

    const failures = () => entries.filter(
        (e) => e.path?.endsWith('/snapshot') && e.status === 503
    );

    await expect.poll(() => failures().length).toBeGreaterThanOrEqual(2);

    const secondFailure = failures()[1];
    const button = page.getByRole('button', { name: '다시 연결' });

    await expect(button).toBeVisible();

    await button.click();
    await button.click();

    // Intentional observation window: manual retry must not bypass backoff.
    await page.waitForTimeout(1000);

    expect(failures()).toHaveLength(2);

    await expect.poll(
        () => failures().length,
        { timeout: 20000 }
    ).toBeGreaterThanOrEqual(3);

    const [first, second, third] = failures();

    expect(second.at - first.at).toBeGreaterThanOrEqual(2800);
    expect(third.at - secondFailure.at).toBeGreaterThanOrEqual(5800);

    await expect(page.locator('.live-board-overlay')).toBeVisible();
    await expect(page.locator('.live-board-map')).toHaveAttribute('inert', '');

    expect(entries.some(
        (e) => e.path?.endsWith('/click')
    )).toBe(false);
});

test('offline: keep board, block input, snapshot on reconnect', async ({ page, context }) => {
    await enter(page, 'click');
    await ready(page);
    try {
        await context.setOffline(true);
        await expect(page.locator('.live-board-overlay')).toContainText('인터넷 연결이 끊겼습니다');
        await expect(page.locator('.live-board-map')).toHaveAttribute('inert', '');
        await expect(board(page).locator('.game-tile--wei')).toHaveCount(1);
        const snapshot = page.waitForResponse((r) => endpoint(r, 'snapshot', 200));
        await context.setOffline(false);
        await snapshot;
        await ready(page);
        await clickResponse(page, 200);
        await captured(page);
    } finally {
        await context.setOffline(false);
    }
});

test('elimination: eliminated country can join another living country', async ({ page }) => {
    await enter(page, 'fallen', '촉');
    await expect(page.getByText(/촉.*국가가 멸망했습니다/)).toBeVisible();
    await page.getByRole('button', { name: '다른 국가로 도전하기' }).click();
    await expect(page).toHaveURL(/\/country(?:\?|$)/);
    await selectCountry(page, '위');
    await ready(page);
    await expect(page.locator('.game-page-identity h1')).toContainText('위');
});

test('finished: server result route and winner', async ({ page }) => {
    await enter(page, 'finished');
    await expect(page).toHaveURL(/\/result\?gameId=1$/);
    await expect(page.getByRole('heading', { name: /위.*승리/ })).toBeVisible();
    await expect(page.getByText(/217칸/)).toBeVisible();
});

async function replay(page, country) {
    await page.goto(country ? '/replay/elimination?mock=true&demo=events&country=2' : '/replay?mock=true&demo=events');
    await expect(page.getByRole('heading', { name: country ? '촉나라 멸망 리플레이' : '전체 전쟁 리플레이' })).toBeVisible();
    await expect(page.locator('.replay-board .game-tile')).toHaveCount(361);
    await expect(page.locator('.replay-board button')).toHaveCount(0);
    return page.getByRole('slider', { name: '리플레이 시간 탐색' });
}

test('replay: playback, pause, speed, deterministic seek and replay', async ({ page }) => {
    const slider = await replay(page, false);
    const speed = page.getByLabel('배속');
    for (const value of ['0.5', '1', '2', '4']) {
        await speed.selectOption(value);
        await expect(speed).toHaveValue(value);
    }
    await page.getByRole('button', { name: /▶ 재생/ }).click();
    await expect.poll(async () => Number(await slider.inputValue())).toBeGreaterThan(1000);
    await page.getByRole('button', { name: /일시정지/ }).click();
    const paused = await slider.inputValue();
    // A short intentional delay asserts that the paused clock does not advance.
    await page.waitForTimeout(350);
    await expect(slider).toHaveValue(paused);
    await slider.focus();
    await slider.press('End');
    await expect(page.locator('.replay-board .game-tile--wei')).toHaveCount(217);
    await expect(page.locator('.replay-board .game-tile--shu')).toHaveCount(0);
    await slider.press('Home');
    await expect(page.locator('.replay-board .game-tile--wei')).toHaveCount(1);
    await page.getByRole('button', { name: '다음 사건' }).click();
    await expect(page.locator('.replay-board .game-tile-timer')).toBeVisible();
    await slider.focus();
    await slider.press('End');
    await expect(page.locator('.replay-board .game-tile--wei')).toHaveCount(217);
    await page.getByRole('button', { name: /다시 재생/ }).click();
    await expect(page.getByRole('button', { name: /일시정지/ })).toBeVisible();
    await expect.poll(async () => Number(await slider.inputValue())).toBeLessThan(5000);
});

test('elimination replay: ends at country elimination, not final victory', async ({ page }) => {
    const slider = await replay(page, true);
    await slider.focus();
    await slider.press('End');
    await expect(page.locator('.replay-board .game-tile--shu')).toHaveCount(0);
    await expect(page.locator('.replay-board .game-tile--wei')).toHaveCount(189);
    await expect(page.locator('.replay-focus')).toContainText('멸망');
    await expect(page.getByRole('heading', { name: '전쟁 현황 · v25' })).toBeVisible();
    await slider.press('Home');
    await expect(page.locator('.replay-board .game-tile--shu')).toHaveCount(1);
    await slider.press('End');
    await expect(page.locator('.replay-board .game-tile--shu')).toHaveCount(0);
});

test('live UI: menu preserves board geometry and ranks update on capture', async ({ page }) => {
    await enter(page, 'click');
    await ready(page);
    const before = await board(page).boundingBox();
    const menu = page.locator('#live-game-info');
    const toggle = page.getByRole('button', { name: '게임 메뉴 열기' });
    await toggle.click();
    await expect(menu).toBeVisible();
    await expect(menu.getByTestId('live-own-territory')).toHaveText('1칸');
    await expect(menu.locator('.game-menu-ranking li')).toHaveCount(4);
    await expect(menu.getByTestId('live-rank-1')).toContainText('0.3%');
    const after = await board(page).boundingBox();
    expect(before).not.toBeNull();
    expect(after).not.toBeNull();
    for (const key of ['x', 'y', 'width', 'height']) expect(Math.abs(before[key] - after[key])).toBeLessThan(1);
    await page.keyboard.press('Escape');
    await expect(menu).toHaveCount(0);
    await expect(toggle).toBeFocused();
    await clickResponse(page, 200);
    await toggle.click();
    await captured(page);
    await expect(menu.getByTestId('live-own-territory')).toHaveText('2칸');
    await expect(menu.getByTestId('live-rank-1')).toContainText('0.6%');
    await expect(menu.locator('.game-menu-ranking li').first()).toHaveAttribute('data-testid', 'live-rank-1');
});

test('live UI: tile inspection uses confirmed state and offline menu marks stale data', async ({ page, context }) => {
    await enter(page, 'click');
    await ready(page);
    await target(page).hover();
    const tooltip = page.getByRole('tooltip');
    await expect(tooltip).toContainText('R1 C2');
    await expect(tooltip).toContainText('미점령');
    await expect(tooltip).toContainText('인접 칸 클릭 가능');
    await clickResponse(page, 200);
    await expect(tooltip).toContainText('위나라');
    await expect(tooltip).toContainText('초');
    const toggle = page.getByRole('button', { name: '게임 메뉴 열기' });
    await toggle.click();
    await expect(tooltip).toHaveCount(0);
    await expect(page.locator('.game-page-status')).toContainText('연결 정상');
    try {
        await context.setOffline(true);
        await expect(page.locator('.game-page-status')).toContainText('연결 장애');
        await expect(page.locator('#live-game-info')).toContainText('마지막 정상 수신 상태입니다.');
        await expect(page.locator('.live-board-map')).toHaveAttribute('inert', '');
        const snapshot = page.waitForResponse((r) => endpoint(r, 'snapshot', 200));
        await context.setOffline(false);
        await snapshot;
        await ready(page);
        await expect(page.locator('#live-game-info .live-info-warning')).toHaveCount(0);
    } finally {
        await context.setOffline(false);
    }
});


test('click victory: crossing threshold emits game_end and opens final result', async ({ page }) => {
    await enter(page, 'clickwin');
    await ready(page);
    await expect(board(page).locator('.game-tile--wei')).toHaveCount(216);
    await expect(target(page)).toHaveClass(/game-tile--neutral/);
    const ending = page.waitForResponse(async (response) => {
        if (!endpoint(response, 'changes', 200)) return false;
        const body = await response.json().catch(() => null);
        return body?.data?.changes?.some((event) => event.type === 'game_end') ?? false;
    }, { timeout: 18_000 });
    const result = page.waitForResponse((response) => endpoint(response, 'result', 200), { timeout: 20_000 });
    await clickResponse(page, 200);
    const delta = (await (await ending).json()).data;
    const end = delta.changes.find((event) => event.type === 'game_end');
    const capture = delta.changes.find((event) => event.type === 'captured' && event.payload.cellId === '1-0');
    expect(capture?.version).toBe(end.version);
    expect(end.payload.countryId).toBe('1');
    const final = (await (await result).json()).data;
    expect(String(final.winnerCountryId)).toBe('1');
    expect(final.countries.find((country) => String(country.countryId) === '1').territoryCount).toBe(217);
    await expect(page).toHaveURL(/\/result\?gameId=1$/);
    await expect(page.getByRole('heading', { name: /위.*승리/ })).toBeVisible();
});

test('explicit resync: SNAPSHOT_REQUIRED still triggers full snapshot', async ({ page }) => {
    await enter(page, 'resync');
    await ready(page);

    const entries = logs.get(page);

    await expect.poll(() => entries.some(
        (e) => e.path?.endsWith('/changes') && e.status === 409
    )).toBe(true);

    const required = entries.findIndex(
        (e) => e.path?.endsWith('/changes') && e.status === 409
    );

    await expect.poll(() => entries.slice(required + 1).some(
        (e) => e.path?.endsWith('/snapshot') && e.status === 200
    )).toBe(true);

    const recovered = entries.findIndex(
        (e, i) => i > required &&
            e.path?.endsWith('/snapshot') &&
            e.status === 200
    );

    await expect.poll(() => entries.slice(recovered + 1).some(
        (e) => e.path?.endsWith('/changes') && e.status === 200
    )).toBe(true);

    await ready(page);
    await expect(page.locator('.live-board-overlay')).toHaveCount(0);
});

import { defineConfig, devices } from '@playwright/test';

export default defineConfig({
    testDir: './e2e',
    timeout: 60_000,
    expect: { timeout: 20_000 },
    workers: 1,
    retries: 0,
    outputDir: './e2e/.artifacts/results',
    reporter: [['list'], ['html', { outputFolder: './e2e/.artifacts/report', open: 'never' }]],
    use: {
        ...devices['Desktop Chrome'],
        baseURL: 'http://localhost:5175',
        serviceWorkers: 'allow',
        trace: 'retain-on-failure',
        screenshot: 'only-on-failure',
        video: 'retain-on-failure',
    },
    webServer: {
        command: 'npm run dev -- --port 5175 --strictPort',
        url: 'http://localhost:5175',
        env: { VITE_ENABLE_MSW: 'true' },
        reuseExistingServer: false,
        timeout: 60_000,
    },
});

import { defineConfig, devices } from '@playwright/test';

/**
 * End-to-end tests against the mock API (deterministic synthetic data):
 *   npm run mock-api        # http://localhost:8090
 *   npm run start:mock      # http://localhost:4200, proxies /api to the mock
 *   npm run e2e
 * Set E2E_BASE_URL to test another environment (e.g. docker compose on :4200 with the real backend).
 * Not run in unit-test CI.
 */
export default defineConfig({
  testDir: './e2e',
  fullyParallel: false,
  workers: 1, // the mock keeps state (decisions, new issues) in memory
  forbidOnly: !!process.env['CI'],
  retries: process.env['CI'] ? 2 : 0,
  reporter: [['list'], ['html', { open: 'never' }]],
  use: {
    baseURL: process.env['E2E_BASE_URL'] ?? 'http://localhost:4200',
    trace: 'on-first-retry',
    screenshot: 'only-on-failure',
  },
  projects: [{ name: 'desktop-chromium', use: { ...devices['Desktop Chrome'], viewport: { width: 1400, height: 900 } } }],
});

import { defineConfig } from '@playwright/test';

// Runs against the already running full stack (scripts/infra.sh up --app): no webServer.
// Script name is test:stack, so `pnpm test:e2e` and test-affected never start it.
export default defineConfig({
  testDir: 'e2e',
  workers: 1, // one test changes the realm's token lifetime
  reporter: process.env.CI ? 'github' : 'list',
  use: {
    baseURL: `http://localhost:${process.env.SHELL_PORT ?? '3000'}`,
    trace: 'retain-on-failure',
  },
  projects: [{ name: 'chromium', use: { browserName: 'chromium' } }],
});

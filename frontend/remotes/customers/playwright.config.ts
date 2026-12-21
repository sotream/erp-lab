import { defineConfig } from '@playwright/test';

export default defineConfig({
  testDir: 'e2e',
  reporter: process.env.CI ? 'github' : 'list',
  use: { baseURL: 'http://localhost:3000', trace: 'retain-on-failure', reducedMotion: 'reduce' },
  projects: [
    { name: 'chromium', use: { browserName: 'chromium' } },
    {
      name: 'motion',
      grep: /@audit/,
      use: { browserName: 'chromium', reducedMotion: 'no-preference' },
    },
    {
      name: 'forced',
      grep: /@forced/,
      use: { browserName: 'chromium', forcedColors: 'active', reducedMotion: 'reduce' },
    },
  ],
  webServer: [
    {
      command: 'pnpm -C ../../shell dev',
      url: 'http://localhost:3000',
      reuseExistingServer: !process.env.CI,
      timeout: 120_000,
    },
    {
      command: 'pnpm dev',
      url: 'http://localhost:3002/mf-manifest.json',
      reuseExistingServer: !process.env.CI,
      timeout: 120_000,
    },
  ],
});

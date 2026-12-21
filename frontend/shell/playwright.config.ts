import { defineConfig } from '@playwright/test';

const server = (command: string, url: string) => ({
  command,
  url,
  reuseExistingServer: !process.env.CI,
  timeout: 120_000,
});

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
  // the backdrop tests open the real remotes; the typeface tests open each one on its own port
  webServer: [
    server('pnpm dev', 'http://localhost:3000'),
    server('pnpm -C ../remotes/fleet dev', 'http://localhost:3001/mf-manifest.json'),
    server('pnpm -C ../remotes/customers dev', 'http://localhost:3002/mf-manifest.json'),
    server('pnpm -C ../remotes/contracts dev', 'http://localhost:3003/mf-manifest.json'),
  ],
});

import { defineConfig } from 'vitest/config';

export default defineConfig({
  test: {
    css: false,
    environment: 'jsdom',
    include: ['test/**/*.test.{ts,tsx}'],
    setupFiles: ['./test/setup.ts'],
  },
});

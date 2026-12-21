import { defineConfig } from 'vitest/config';

export default defineConfig({
  test: {
    css: false,
    environment: 'jsdom',
    setupFiles: ['./test/setup.ts'],
    include: ['test/**/*.test.{ts,tsx}'],
  },
});

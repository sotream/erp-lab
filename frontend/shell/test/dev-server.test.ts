// @vitest-environment node
import { describe, expect, it } from 'vitest';

const configs = {
  shell: '../rspack.config.ts',
  fleet: '../../remotes/fleet/rspack.config.ts',
  customers: '../../remotes/customers/rspack.config.ts',
  contracts: '../../remotes/contracts/rspack.config.ts',
  billing: '../../remotes/billing/rspack.config.ts',
} as const;

async function load(path: string) {
  const mod = (await import(/* @vite-ignore */ new URL(path, import.meta.url).href)).default;
  return (typeof mod === 'function' ? await mod({}, { mode: 'development' }) : mod) as {
    devServer?: { host?: string };
    preview?: { host?: string };
  };
}

describe('Dev servers on loopback', () => {
  it.each(Object.entries(configs))(
    '%s dev server and preview server host is 127.0.0.1',
    async (_, path) => {
      const cfg = await load(path);
      expect(cfg.devServer?.host).toBe('127.0.0.1');
      expect(cfg.preview?.host).toBe('127.0.0.1');
    },
  );
});

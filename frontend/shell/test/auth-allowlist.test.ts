// @vitest-environment node
// Spec: harden-sign-in "Keycloak internals stay off the app origin" (Path tricks, App cookies stay in the app,
// Shared allowlist). Drives the dev server pieces named in design D1/D6 through rspack.config.ts:
//   - devServer.setupMiddlewares: the first middleware answers 404 for /auth paths that fail the allowlist/guard
//   - devServer.proxy: an entry whose context covers /auth, target ERP_KEYCLOAK_URL, cookie strip in onProxyReq
import { readFileSync } from 'node:fs';
import http from 'node:http';
import type { AddressInfo } from 'node:net';
import { createProxyMiddleware } from 'http-proxy-middleware';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

type Row = { path: string; expect: 'proxied' | '404' | 'shell'; accept?: string; status?: number };
const table = JSON.parse(
  readFileSync(new URL('../../../infra/auth-allowlist.json', import.meta.url), 'utf8'),
) as { rows: Row[] };

type Handler = (req: http.IncomingMessage, res: http.ServerResponse, next: () => void) => void;
type ProxyEntry = {
  context?: string | string[] | ((path: string, req: unknown) => boolean);
  target?: string;
  [k: string]: unknown;
};

async function loadDevServer(keycloakUrl?: string) {
  vi.resetModules();
  if (keycloakUrl) vi.stubEnv('ERP_KEYCLOAK_URL', keycloakUrl);
  const mod = (await import('../rspack.config.ts')) as { default: { devServer: unknown } };
  return mod.default.devServer as {
    setupMiddlewares?: (m: unknown[], server: unknown) => unknown[];
    proxy?: ProxyEntry[];
  };
}

function authEntry(proxy: ProxyEntry[] | undefined) {
  // By behaviour: /auth is proxied, /authfoo is not (it falls through to the shell like in nginx).
  const entry = proxy?.find((p) =>
    typeof p.context === 'function'
      ? p.context('/auth', {}) && !p.context('/authfoo', {})
      : [p.context].flat().includes('/auth'),
  );
  expect(entry, 'devServer.proxy has an entry for /auth').toBeDefined();
  return entry as ProxyEntry;
}

function listen(server: http.Server) {
  return new Promise<number>((resolve) =>
    server.listen(0, '127.0.0.1', () => resolve((server.address() as AddressInfo).port)),
  );
}

// ---- allowlist table in the dev middleware ----

describe('dev middleware against infra/auth-allowlist.json', () => {
  async function guard(): Promise<Handler> {
    const dev = await loadDevServer();
    expect(typeof dev.setupMiddlewares, 'devServer.setupMiddlewares exists').toBe('function');
    const list = dev.setupMiddlewares?.([], { app: {} }) as unknown[];
    const first = list[0] as Handler | { middleware: Handler } | undefined;
    expect(first, 'setupMiddlewares puts the /auth guard first').toBeDefined();
    return typeof first === 'function' ? first : (first as { middleware: Handler }).middleware;
  }

  function run(handler: Handler, path: string, accept?: string) {
    const req = {
      url: path,
      method: 'GET',
      headers: accept ? { accept } : {},
    } as http.IncomingMessage;
    const out = { status: 0, ended: false, next: false };
    const res = {
      statusCode: 200,
      setHeader() {},
      writeHead(code: number) {
        out.status = code;
        return res;
      },
      end() {
        out.ended = true;
        if (!out.status) out.status = res.statusCode;
      },
    } as unknown as http.ServerResponse;
    handler(req, res, () => {
      out.next = true;
    });
    return out;
  }

  for (const row of table.rows) {
    const name = `${row.expect}: ${row.path}`;
    if (row.expect === '404') {
      it(`answers 404 ${name}`, async () => {
        const out = run(await guard(), row.path, row.accept);
        expect(out.status).toBe(404);
        expect(out.ended).toBe(true);
        expect(out.next).toBe(false);
      });
    } else {
      it(`passes on ${name}`, async () => {
        const out = run(await guard(), row.path, row.accept);
        expect(out.next).toBe(true);
        expect(out.ended).toBe(false);
      });
    }
  }
});

// ---- cookie strip in the dev proxy ----

describe('dev proxy cookie strip against a local target', () => {
  let target: http.Server;
  let front: http.Server;
  let frontPort: number;
  const seen: { cookie?: string; url?: string }[] = [];

  beforeEach(async () => {
    seen.length = 0;
    target = http.createServer((req, res) => {
      seen.push({ cookie: req.headers.cookie, url: req.url });
      res.end('ok');
    });
    const targetPort = await listen(target);
    const dev = await loadDevServer(`http://127.0.0.1:${targetPort}`);
    const entry = authEntry(dev.proxy);
    const { context, ...options } = entry;
    const proxy = (createProxyMiddleware as (o: object) => Handler)({
      ...options,
      pathFilter: context,
    });
    front = http.createServer((req, res) => proxy(req, res, () => res.writeHead(599).end()));
    frontPort = await listen(front);
  });

  afterEach(async () => {
    vi.unstubAllEnvs();
    await Promise.all([target, front].filter(Boolean).map((s) => new Promise((r) => s.close(r))));
  });

  const path = '/auth/realms/erp-lab/protocol/openid-connect/auth';
  const cases: [string, string, string | undefined][] = [
    ['ERP_SESSION at the start', 'ERP_SESSION=a; KC_X=1; OTHER=2', 'KC_X=1; OTHER=2'],
    ['ERP_SESSION in the middle', 'KC_X=1; ERP_SESSION=a; OTHER=2', 'KC_X=1; OTHER=2'],
    ['ERP_SESSION at the end', 'KC_X=1; OTHER=2; ERP_SESSION=a', 'KC_X=1; OTHER=2'],
    ['ERP_SESSION as the only cookie', 'ERP_SESSION=a', undefined],
    ['XSRF-TOKEN at the start', 'XSRF-TOKEN=t; KC_X=1', 'KC_X=1'],
    ['XSRF-TOKEN in the middle', 'KC_X=1; XSRF-TOKEN=t; OTHER=2', 'KC_X=1; OTHER=2'],
    ['XSRF-TOKEN at the end', 'KC_X=1; XSRF-TOKEN=t', 'KC_X=1'],
    ['XSRF-TOKEN as the only cookie', 'XSRF-TOKEN=t', undefined],
    ['both, around another', 'ERP_SESSION=a; KC_X=1; XSRF-TOKEN=t', 'KC_X=1'],
    ['duplicated ERP_SESSION', 'ERP_SESSION=a; K=1; ERP_SESSION=c', 'K=1'],
    ['duplicated XSRF-TOKEN', 'XSRF-TOKEN=b; XSRF-TOKEN=c', undefined],
    ['both, only cookies', 'XSRF-TOKEN=t; ERP_SESSION=a', undefined],
    ['look-alike names are kept', 'MY_ERP_SESSION=1; ERP_SESSION=a', 'MY_ERP_SESSION=1'],
  ];

  for (const [name, sent, kept] of cases) {
    it(`App cookies stay in the app: ${name}`, async () => {
      const res = await fetch(`http://127.0.0.1:${frontPort}${path}`, {
        headers: { cookie: sent },
      });
      expect(res.status).toBe(200);
      expect(seen).toHaveLength(1);
      const got = seen[0]?.cookie;
      expect(got ?? '').not.toMatch(/(^|[; ])ERP_SESSION=/);
      expect(got ?? '').not.toContain('XSRF-TOKEN');
      expect(got ? got.replace(/\s+/g, ' ').trim() : undefined).toBe(kept);
    });
  }
});

import { readFileSync } from 'node:fs';
import type { ClientRequest, IncomingMessage, ServerResponse } from 'node:http';
import { defineConfig } from '@rspack/cli';
import { rspack } from '@rspack/core';
import { securityHeaders } from '@erp/security-headers';
import { ModuleFederationPlugin } from '@module-federation/enhanced/rspack';

// /auth allowlist, same regex as infra/docker/nginx-spa.conf (design D6). Matched on the raw path, no normalisation.
const AUTH_ALLOWED =
  /^\/auth\/(realms\/erp-lab\/(protocol\/openid-connect\/(auth|logout(\/logout-confirm)?)$|login-actions\/)|resources\/[^/]+\/(common\/erp-lab\/((tokens|base|fonts)\.css|fonts\/[^/]+\.woff2)|login\/erp-lab\/css\/erp-lab\.css)$)/;
// raw-URI guard (same as nginx): dot-segments, matrix params, double slashes, percent-encoding, control characters
// eslint-disable-next-line no-control-regex -- control characters are exactly what the guard refuses
const AUTH_TRICKS = /(;|\.\.|\/\/|\/\.(\/|$)|%[0-9a-fA-F]{2}|[\x01-\x1f\x7f])/;
const APP_COOKIES = /^\s*(ERP_SESSION|XSRF-TOKEN)=/;

// Remote origins for the CSP, read when the config loads (design D2); editing an origin needs a restart.
// Unlike the runtime loader (ADR 0003), which drops bad entries, this fails fast: a silent empty R would block every remote.
function readRemoteOrigins(): string[] {
  const file = 'public/remotes.json';
  let entries: unknown;
  try {
    entries = JSON.parse(readFileSync(new URL(`./${file}`, import.meta.url), 'utf8'));
  } catch (cause) {
    throw new Error(`Cannot read ${file} for the CSP`, { cause });
  }
  if (!Array.isArray(entries)) throw new Error(`${file} must be an array`);
  const origins = entries.map((entry, i) => {
    try {
      return new URL((entry as { url: string }).url).origin;
    } catch (cause) {
      throw new Error(`${file} entry ${i} (${JSON.stringify(entry)}) has no valid "url"`, {
        cause,
      });
    }
  });
  return [...new Set(origins)];
}
const remoteOrigins = readRemoteOrigins();
// e2e/ports.ts reads the literal `port 3000` from devServer/preview; keep them in sync with this.
const port = 3000;
const wsOrigins = [
  `ws://localhost:${port}`,
  ...remoteOrigins.map((o) => o.replace(/^http(s?):/, 'ws$1:')),
];

// No static remotes: the shell learns them from /remotes.json at runtime.
export default defineConfig({
  entry: './src/index.ts',
  output: { publicPath: 'auto', clean: true },
  lazyCompilation: false, // see fleet rspack.config.ts
  experiments: { css: true },
  resolve: { extensions: ['.ts', '.tsx', '.js'] },
  module: {
    rules: [
      { test: /\.css$/, type: 'css/auto' },
      {
        test: /\.tsx?$/,
        exclude: /node_modules/,
        loader: 'builtin:swc-loader',
        options: {
          jsc: {
            parser: { syntax: 'typescript', tsx: true },
            transform: { react: { runtime: 'automatic' } },
          },
        },
      },
    ],
  },
  plugins: [
    new ModuleFederationPlugin({
      name: 'shell',
      shared: {
        react: { singleton: true },
        'react-dom': { singleton: true },
        'react-router': { singleton: true },
        '@erp/auth': { singleton: true },
        '@erp/icons': { singleton: true },
        '@erp/ui': { singleton: true },
      },
      dts: false,
    }),
    new rspack.HtmlRspackPlugin({ template: './index.html', publicPath: '/' }),
    new rspack.CopyRspackPlugin({ patterns: [{ from: 'public' }] }),
  ],
  devServer: {
    host: '127.0.0.1',
    port: 3000,
    client: { webSocketURL: `ws://localhost:${port}/ws` },
    historyApiFallback: true,
    headers: { 'Cache-Control': 'no-store', ...securityHeaders({ remoteOrigins, wsOrigins }) },
    // 404 for /auth paths outside the allowlist, before the proxy and the history fallback
    setupMiddlewares: (middlewares) => {
      middlewares.unshift((req: IncomingMessage, res: ServerResponse, next: () => void) => {
        const path = (req.url ?? '').split('?')[0] ?? '';
        if (!/^\/auth(\/|$)/.test(path)) return next();
        if (AUTH_ALLOWED.test(path) && !AUTH_TRICKS.test(path)) return next();
        res.statusCode = 404;
        res.end();
      });
      return middlewares;
    },
    // xfwd and no changeOrigin: the gateway builds the OIDC redirect_uri from the shell origin
    proxy: [
      {
        context: ['/api', '/oauth2', '/login', '/logout'],
        target: process.env.ERP_GATEWAY_URL ?? 'http://localhost:8080',
        xfwd: true,
      },
      {
        // Keycloak on the shell origin (D1): no xfwd (Keycloak ignores forwarding headers), app cookies stay out
        // only /auth and /auth/..., not /authfoo (same as nginx)
        context: (pathname: string) => /^\/auth(\/|$)/.test(pathname),
        target: process.env.ERP_KEYCLOAK_URL ?? 'http://localhost:8180',
        on: {
          proxyReq: (proxyReq: ClientRequest) => {
            const kept = (proxyReq.getHeader('cookie') as string | undefined)
              ?.split(';')
              .filter((c) => !APP_COOKIES.test(c))
              .join(';');
            if (kept?.trim()) proxyReq.setHeader('cookie', kept.trim());
            else proxyReq.removeHeader('cookie');
          },
        },
      },
    ],
  },
  // preview serves dist; same port and fallback as dev.
  // (rspack preview reads the `preview` key)
  preview: {
    host: '127.0.0.1',
    port: 3000,
    headers: securityHeaders({ remoteOrigins }),
    historyApiFallback: true,
  },
});

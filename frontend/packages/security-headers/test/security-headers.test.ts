import { describe, expect, it } from 'vitest';
import { securityHeaders } from '../index.js';

describe('securityHeaders', () => {
  it('shell policy lists the remote origins and the dev sockets', () => {
    const h = securityHeaders({
      remoteOrigins: ['http://localhost:3001', 'http://localhost:3002'],
      wsOrigins: ['ws://localhost:3000'],
    });
    expect(h['Content-Security-Policy']).toBe(
      "default-src 'self'; script-src 'self' http://localhost:3001 http://localhost:3002; " +
        "style-src 'self' http://localhost:3001 http://localhost:3002; font-src 'self'; img-src 'self'; " +
        "connect-src 'self' http://localhost:3001 http://localhost:3002 ws://localhost:3000; " +
        "object-src 'none'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'",
    );
  });

  it('remote policy has an empty R and its own socket', () => {
    const csp = securityHeaders({ wsOrigins: ['ws://localhost:3001'] })['Content-Security-Policy'];
    expect(csp).toContain("script-src 'self'; style-src 'self';");
    expect(csp).toContain("connect-src 'self' ws://localhost:3001;");
  });

  it('sends the three other headers and no HSTS', () => {
    const h = securityHeaders();
    expect(h['X-Content-Type-Options']).toBe('nosniff');
    expect(h['Referrer-Policy']).toBe('same-origin');
    expect(h['Permissions-Policy']).toBe(
      'camera=(), microphone=(), geolocation=(), payment=(), usb=()',
    );
    expect(Object.keys(h)).not.toContain('Strict-Transport-Security');
    expect(h['Content-Security-Policy']).toContain("connect-src 'self';");
  });

  it('shell preview shape: remotes, no sockets', () => {
    const h = securityHeaders({ remoteOrigins: ['http://localhost:3001'], wsOrigins: [] });
    expect(h['Content-Security-Policy']).toContain("connect-src 'self' http://localhost:3001;");
    expect(h['Content-Security-Policy']).not.toContain('ws:');
  });

  it('returns exactly the four headers', () => {
    expect(Object.keys(securityHeaders()).sort()).toEqual([
      'Content-Security-Policy',
      'Permissions-Policy',
      'Referrer-Policy',
      'X-Content-Type-Options',
    ]);
  });
});

// Security headers of the shell and remote dev servers (harden-platform design D2/D3). Plain JS: Node does not
// strip types under node_modules, where the rspack configs import this from.
export function securityHeaders({ remoteOrigins = [], wsOrigins = [] } = {}) {
  const r = remoteOrigins.length ? ` ${remoteOrigins.join(' ')}` : '';
  const ws = wsOrigins.length ? ` ${wsOrigins.join(' ')}` : '';
  return {
    'Content-Security-Policy': [
      "default-src 'self'",
      `script-src 'self'${r}`,
      `style-src 'self'${r}`,
      "font-src 'self'",
      "img-src 'self'",
      `connect-src 'self'${r}${ws}`,
      "object-src 'none'",
      "base-uri 'none'",
      "form-action 'self'",
      "frame-ancestors 'none'",
    ].join('; '),
    'X-Content-Type-Options': 'nosniff',
    'Referrer-Policy': 'same-origin',
    'Permissions-Policy': 'camera=(), microphone=(), geolocation=(), payment=(), usb=()',
  };
}

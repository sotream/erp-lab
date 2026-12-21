// Contract: the remote-origin dev scenarios of the `security-headers` spec (harden-platform task 2.2), Fleet dev
// server on 3001. Red until task 2.6: no header is sent yet.
import { expect, test } from '@erp/a11y-testing';

const POLICY = [
  "default-src 'self'",
  "script-src 'self'",
  "style-src 'self'",
  "font-src 'self'",
  "img-src 'self'",
  "connect-src 'self' ws://localhost:3001",
  "object-src 'none'",
  "base-uri 'none'",
  "form-action 'self'",
  "frame-ancestors 'none'",
].join('; ');

const all = (res: { headersArray(): { name: string; value: string }[] }, name: string) =>
  res
    .headersArray()
    .filter((h) => h.name.toLowerCase() === name)
    .map((h) => h.value);

test('Remote policy in dev', async ({ request }) => {
  const res = await request.get('http://localhost:3001/');
  expect(all(res, 'content-security-policy')).toEqual([POLICY]);
});

test('Headers in dev: Fleet remote', async ({ request }) => {
  const res = await request.get('http://localhost:3001/');
  expect(all(res, 'x-content-type-options')).toEqual(['nosniff']);
  expect(all(res, 'referrer-policy')).toEqual(['same-origin']);
  expect(all(res, 'permissions-policy')).toEqual([
    'camera=(), microphone=(), geolocation=(), payment=(), usb=()',
  ]);
  expect(all(res, 'strict-transport-security')).toEqual([]);
});

test('Remote assets still load cross-origin', async ({ request }) => {
  const res = await request.get('http://localhost:3001/mf-manifest.json', {
    headers: { Origin: 'http://localhost:3000' },
  });
  expect(all(res, 'access-control-allow-origin')).toHaveLength(1);
  // The manifest is a remote server response too: it carries the policy.
  expect(all(res, 'content-security-policy')).toEqual([POLICY]);
});

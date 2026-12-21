// Self-tests of the CSP guard (design D7). Pages are served with a policy that forbids inline script.
// A guard failure is the expected outcome of the violation tests, so they use test.fail().
import { createServer, type Server } from 'node:http';
import { expect, test } from '../src/index';

const doc = (body: string) =>
  `<!doctype html><html lang="en"><head><title>t</title></head><body>${body}</body></html>`;
const inline = doc('<script>document.title = "ran"</script>');

let server: Server;
let origin: string;
test.beforeAll(async () => {
  server = createServer((req, res) => {
    res.setHeader('content-type', 'text/html');
    res.setHeader('content-security-policy', "default-src 'self'; script-src 'self'");
    res.end(req.url === '/inline' ? inline : doc('<p>clean</p>'));
  });
  await new Promise<void>((r) => server.listen(0, '127.0.0.1', r));
  origin = `http://127.0.0.1:${(server.address() as { port: number }).port}`;
});
test.afterAll(() => new Promise((r) => server.close(r)));

test('A clean page passes the guard', async ({ page }) => {
  await page.goto(`${origin}/`);
  await expect(page.getByText('clean')).toBeVisible();
});

test('A page with an inline script fails the guard', async ({ page }) => {
  test.fail();
  await page.goto(`${origin}/inline`);
  await expect(page).toHaveTitle('t');
});

test('A violation in a context from browser.newContext fails the guard', async ({ browser }) => {
  test.fail();
  const context = await browser.newContext();
  const page = await context.newPage();
  await page.goto(`${origin}/inline`);
  await context.close();
});

test.describe('opted out', () => {
  test.use({ allowCspViolations: true });
  test('The opt-out lets a violation through', async ({ page }) => {
    await page.goto(`${origin}/inline`);
    await expect(page).toHaveTitle('t');
  });
});

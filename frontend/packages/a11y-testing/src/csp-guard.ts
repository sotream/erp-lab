// CSP guard (harden-platform design D7): `test` fails when any page of the test raised a Content Security Policy
// violation. Contexts made through `browser.newContext()` (the stack e2e does) are covered as well as the default one.
import { test as base, type BrowserContext } from '@playwright/test';

export { expect } from '@playwright/test';

type Options = { allowCspViolations: boolean };

const RECORD = `document.addEventListener('securitypolicyviolation', (e) =>
  window.__erpCspViolation?.(e.blockedURI + ' blocked by ' + e.violatedDirective));`;

export const test = base.extend<Options & { cspGuard: void }>({
  allowCspViolations: [false, { option: true }],
  cspGuard: [
    async ({ browser, context, allowCspViolations }, use) => {
      const seen: string[] = [];
      const watch = async (ctx: BrowserContext) => {
        await ctx.exposeFunction('__erpCspViolation', (m: string) => seen.push(`event: ${m}`));
        await ctx.addInitScript(RECORD);
        ctx.on('page', (p) =>
          p.on('console', (m) => {
            if (/content security policy/i.test(m.text())) seen.push(`console: ${m.text()}`);
          }),
        );
      };
      const newContext = browser.newContext.bind(browser);
      browser.newContext = async (o) => {
        const ctx = await newContext(o);
        await watch(ctx);
        return ctx;
      };
      await watch(context);
      await use();
      browser.newContext = newContext;
      if (!allowCspViolations && seen.length)
        throw new Error(
          `Content Security Policy violations:\n${seen.map((s) => `  ${s}`).join('\n')}`,
        );
    },
    { auto: true },
  ],
});

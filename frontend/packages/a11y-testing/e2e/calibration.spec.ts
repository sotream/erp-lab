// Calibration against real pixels (design D2): glass over each field is rendered from the real tokens.css, base.css
// and the `header, nav, main > p` block of shell.css; the brightest pixel must not be brighter than the background
// the check computes. Uses glassBackground(tokensCss, field) from src/index (see text-contrast.spec.ts header).
import { expect, test } from '@playwright/test';
import * as h from '../src/index';
import { glassBlock, lum, shellPage, tokensCss } from './fixtures';

const fields = [...tokensCss.matchAll(/(--field-[a-z]):/g)].map((m) => m[1]);

test('Calibration against real pixels: the glass rule was found', () => {
  expect(glassBlock).toContain('backdrop-filter');
  expect(fields.length).toBeGreaterThanOrEqual(3);
});

for (const field of fields) {
  test(`Calibration against real pixels: glass over ${field}`, async ({ page }) => {
    await page.setContent(
      shellPage(
        `<div id="stage" style="padding:40px;background:var(${field}),var(--color-paper-3)"><header style="height:120px"></header></div>`,
      ),
    );
    // interior only: the 1px lit edge is not text background
    const box = (await page.locator('header').boundingBox())!;
    const shot = await page.screenshot({
      clip: { x: box.x + 8, y: box.y + 8, width: box.width - 16, height: box.height - 16 },
    });
    const brightest = await page.evaluate(async (b64) => {
      const img = new Image();
      img.src = `data:image/png;base64,${b64}`;
      await img.decode();
      const c = document.createElement('canvas');
      c.width = img.width;
      c.height = img.height;
      const ctx = c.getContext('2d', { willReadFrequently: true })!;
      ctx.drawImage(img, 0, 0);
      const d = ctx.getImageData(0, 0, c.width, c.height).data;
      let best = [0, 0, 0];
      let bl = -1;
      const lin = (v: number) => ((v /= 255) <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4);
      for (let i = 0; i < d.length; i += 4) {
        const l = 0.2126 * lin(d[i]) + 0.7152 * lin(d[i + 1]) + 0.0722 * lin(d[i + 2]);
        if (l > bl) [bl, best] = [l, [d[i], d[i + 1], d[i + 2]]];
      }
      return best;
    }, shot.toString('base64'));
    const computed = h.glassBackground(tokensCss, field);
    expect(lum(brightest)).toBeLessThanOrEqual(lum([computed.r, computed.g, computed.b]) + 0.001);
  });
}

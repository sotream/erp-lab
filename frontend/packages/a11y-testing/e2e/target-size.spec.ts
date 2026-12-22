import { expect, test } from '@playwright/test';
import { expectTargetSize } from '../src/index';

test('target size ignores float noise, not a real shortfall', async ({ page }) => {
  await page.setContent(
    '<button style="width:40px;height:24px;transform:scaleY(0.9998);border:0;padding:0">a</button>',
  );
  await expectTargetSize(page);
  await page.setContent('<button style="width:40px;height:23.5px;border:0;padding:0">b</button>');
  await expect(expectTargetSize(page)).rejects.toThrow('smaller than 24x24');
});

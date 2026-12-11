import AxeBuilder from '@axe-core/playwright';
import { expect, test } from '@playwright/test';

export async function checkAccessibility(page, checkpoint) {
  const result = await new AxeBuilder({ page })
    .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'])
    .analyze();
  const violations = result.violations.map(({ id, nodes }) => ({
    id,
    nodes: nodes.map(({ target, failureSummary }) => ({ target, failureSummary })),
  }));
  if (violations.length) {
    await test.info().attach(checkpoint, {
      body: JSON.stringify(violations, null, 2),
      contentType: 'application/json',
    });
  }
  expect.soft(violations, checkpoint).toEqual([]);
}

export async function activateWithKeyboard(page, control, key = 'Enter') {
  await control.focus();
  await expect(control).toBeFocused();
  await page.keyboard.press(key);
}

import { expect } from '@playwright/test';

export async function openWorkspacePage(page, name) {
  const menu = page.getByRole('button', { name: 'Open workspace menu' });
  if (await menu.isVisible()) {
    await menu.click();
    const drawer = page.getByRole('dialog', { name: 'Workspace menu' });
    await drawer.getByRole('link', { name, exact: true }).click();
    await expect(drawer).toBeHidden();
    return;
  }
  await page
    .getByRole('navigation', { name: 'Workspace', exact: true })
    .getByRole('link', { name, exact: true })
    .click();
}

export async function expectNoPageOverflow(page) {
  await expect
    .poll(() =>
      page.evaluate(
        () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
      ),
    )
    .toBeLessThanOrEqual(1);
}

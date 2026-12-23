import { createHmac, randomUUID } from 'node:crypto';
import { expect, test } from '@playwright/test';
import { activateWithKeyboard, checkAccessibility } from './accessibility.mjs';
import { expectNoPageOverflow, openWorkspacePage } from './responsive.mjs';

const date = process.env.PLAYSLOT_E2E_DATE;
const secret = process.env.PLAYSLOT_E2E_WEBHOOK_SECRET;
if (!date || !secret) throw new Error('Missing disposable backend fixture configuration.');

const checkout = `
  window.Razorpay = class {
    constructor(options) { this.options = options; }
    on() {}
    close() { this.button?.remove(); }
    open() {
      this.button = document.createElement('button');
      this.button.textContent = 'Approve test payment';
      this.button.dataset.order = this.options.order_id;
      this.button.dataset.amount = this.options.amount;
      this.button.onclick = () => { this.close(); this.options.handler(); };
      document.body.append(this.button);
    }
  };
`;

test('registered customer books, pays and cancels a discovered session', async ({
  page,
  request,
}) => {
  await page.route('https://checkout.razorpay.com/v1/checkout.js', (route) =>
    route.fulfill({ contentType: 'text/javascript', body: checkout }),
  );
  await page.route('https://tile.openstreetmap.org/**', (route) => route.abort());

  const email = `customer-${randomUUID()}@example.test`;
  const password = `Test-only-${randomUUID()}`;
  await page.goto('/register', { waitUntil: 'domcontentloaded' });
  await expect(page.getByRole('heading', { name: 'Create your account' })).toBeVisible();
  await checkAccessibility(page, 'Customer registration');
  const emailField = page.getByRole('textbox', { name: 'Email', exact: true });
  const passwordField = page.getByLabel(/^Password/);
  await emailField.fill(email);
  await page.keyboard.press('Tab');
  await expect(passwordField).toBeFocused();
  await passwordField.fill(password);
  await page.getByRole('button', { name: 'Create your account' }).click();
  await expect(page.getByRole('heading', { name: 'Sign in' })).toBeVisible();
  await page.getByRole('textbox', { name: 'Email', exact: true }).fill(email);
  await page.getByLabel(/^Password/).fill(password);
  const [login] = await Promise.all([
    page.waitForResponse(
      (response) =>
        response.url().endsWith('/api/v1/auth/login') && response.request().method() === 'POST',
      { timeout: 30_000 },
    ),
    activateWithKeyboard(page, page.getByRole('button', { name: 'Sign in', exact: true })),
  ]);
  expect(login.status(), 'Customer sign-in response').toBe(200);
  await expect(page.getByRole('button', { name: 'Sign out' })).toBeVisible();
  await openWorkspacePage(page, 'Discover');

  await page.getByRole('combobox', { name: 'Location' }).selectOption('Bengaluru');
  await page.getByRole('button', { name: 'Tennis', exact: true }).click();
  await activateWithKeyboard(page, page.getByRole('button', { name: 'Search venues' }));
  const marker = page.getByRole('button', { name: 'Playwright Tennis Centre', exact: true });
  await activateWithKeyboard(page, marker, 'Space');
  await expect(marker).toHaveAttribute('aria-pressed', 'true');
  await expect(marker).toHaveCSS('outline-style', 'solid');
  await checkAccessibility(page, 'Discovery filters and map results');
  await expectNoPageOverflow(page);
  await activateWithKeyboard(
    page,
    page.getByRole('link', { name: 'View details for Playwright Tennis Centre' }),
  );
  await expect(page.getByRole('main')).toBeFocused();
  await page.getByLabel('Date', { exact: true }).fill(date);
  const slot = page.getByRole('button', { name: /₹150/ });
  await expect(slot).toBeEnabled();
  await slot.focus();
  await page.keyboard.press('Shift+Tab');
  await page.keyboard.press('Tab');
  await expect(slot).toBeFocused();
  await page.keyboard.press('Space');
  await expect(slot).toHaveAttribute('aria-pressed', 'true');
  await expect(slot).toHaveCSS('outline-style', 'solid');
  await checkAccessibility(page, 'Venue details and selected slot');
  await expectNoPageOverflow(page);
  await activateWithKeyboard(page, page.getByRole('button', { name: 'Continue to checkout' }));
  await expect(page.getByRole('heading', { name: 'Checkout' })).toBeVisible();
  await page.getByRole('button', { name: 'Reserve sessions' }).click();
  await expect(page.getByText('Pending payment', { exact: true })).toBeVisible();
  await expect(page.getByRole('status').filter({ hasText: 'Pending payment' })).toBeVisible();
  await checkAccessibility(page, 'Pending booking and payment controls');
  await expectNoPageOverflow(page);
  await page.getByRole('button', { name: 'Pay with Razorpay' }).click();

  const approve = page.getByRole('button', { name: 'Approve test payment' });
  await expect(approve).toHaveAttribute('data-amount', '15000');
  const order = await approve.getAttribute('data-order');
  expect(order).toMatch(/^order_[a-f0-9]{32}$/);
  await approve.click();
  await expect(page.getByText('Payment submitted. Waiting for server verification.')).toBeVisible();
  await expect(page.getByText('Pending payment', { exact: true })).toBeVisible();

  const payment = 'pay_' + order.slice('order_'.length);
  const event = JSON.stringify({
    entity: 'event',
    account_id: 'acc_fixture',
    event: 'payment.captured',
    payload: { payment: { entity: { id: payment, order_id: order } } },
  });
  const webhook = await request.post('/api/v1/webhooks/razorpay', {
    data: event,
    headers: {
      'Content-Type': 'application/json',
      'X-Razorpay-Event-Id': randomUUID(),
      'X-Razorpay-Signature': createHmac('sha256', secret).update(event).digest('hex'),
    },
  });
  expect(webhook.ok()).toBeTruthy();
  const refresh = page.getByRole('button', { name: 'Refresh status', exact: true });
  await expect(refresh).toBeEnabled();
  await activateWithKeyboard(page, refresh);
  await expect(page.getByRole('status').filter({ hasText: /^Confirmed$/ })).toBeVisible();

  await page.getByRole('link', { name: 'Booking history', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Booking history' })).toBeVisible();
  await expect(page.getByText('Confirmed', { exact: true })).toBeVisible();
  await page.getByRole('link', { name: 'View booking' }).click();
  await checkAccessibility(page, 'Booking details and cancellation entry');
  await activateWithKeyboard(
    page,
    page.getByRole('button', { name: 'Cancel booking', exact: true }),
  );
  const dialog = page.getByRole('dialog', { name: 'Cancel this booking?' });
  await expect(dialog.getByRole('button', { name: 'Keep booking' })).toBeFocused();
  await page.keyboard.press('Escape');
  await expect(dialog).toBeHidden();
  await expect(page.getByRole('button', { name: 'Cancel booking', exact: true })).toBeFocused();
  await activateWithKeyboard(
    page,
    page.getByRole('button', { name: 'Cancel booking', exact: true }),
  );
  await dialog.getByRole('button', { name: 'Confirm cancellation' }).click();
  await expect(page.getByText('Cancelled', { exact: true })).toBeVisible();
  await page.getByRole('link', { name: 'Booking history', exact: true }).click();
  await expect(page.getByText('Cancelled', { exact: true })).toBeVisible();
});

test('mobile workspace menu and skip link work from the keyboard', async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto('/', { waitUntil: 'domcontentloaded' });
  await page.keyboard.press('Tab');
  await expect(page.getByRole('link', { name: 'Skip to content' })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('main')).toBeFocused();
  const menu = page.getByRole('button', { name: 'Open workspace menu' });
  await activateWithKeyboard(page, menu);
  const drawer = page.getByRole('dialog', { name: 'Workspace menu' });
  await expect(drawer).toBeVisible();
  await checkAccessibility(page, 'Mobile workspace menu');
  await page.keyboard.press('Escape');
  await expect(drawer).toBeHidden();
  await expect(menu).toBeFocused();
});

import { createHmac, randomUUID } from 'node:crypto';
import { expect, test } from '@playwright/test';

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
  await page.goto('/register');
  await page.getByRole('textbox', { name: 'Email', exact: true }).fill(email);
  await page.getByLabel(/^Password/).fill(password);
  await page.getByRole('button', { name: 'Create your account' }).click();
  await expect(page.getByRole('heading', { name: 'Sign in' })).toBeVisible();
  await page.getByRole('textbox', { name: 'Email', exact: true }).fill(email);
  await page.getByLabel(/^Password/).fill(password);
  await page.getByRole('button', { name: 'Sign in', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Sign out' })).toBeVisible();
  await page.getByRole('link', { name: 'Discover', exact: true }).click();

  await page.getByRole('combobox', { name: 'Location' }).selectOption('Bengaluru');
  await page.getByRole('button', { name: 'Tennis', exact: true }).click();
  await page.getByRole('button', { name: 'Search venues' }).click();
  await page.getByRole('link', { name: 'View details for Playwright Tennis Centre' }).click();
  await page.getByLabel('Date', { exact: true }).fill(date);
  const slot = page.getByRole('button', { name: /₹150/ });
  await expect(slot).toBeEnabled();
  await slot.click();
  await page.getByRole('button', { name: 'Continue to checkout' }).click();
  await expect(page.getByRole('heading', { name: 'Checkout' })).toBeVisible();
  await page.getByRole('button', { name: 'Reserve sessions' }).click();
  await expect(page.getByText('Pending payment', { exact: true })).toBeVisible();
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
  await expect(page.getByText('Confirmed', { exact: true })).toBeVisible({ timeout: 25000 });

  await page.getByRole('link', { name: 'Booking history', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Booking history' })).toBeVisible();
  await expect(page.getByText('Confirmed', { exact: true })).toBeVisible();
  await page.getByRole('link', { name: 'View booking' }).click();
  await page.getByRole('button', { name: 'Cancel booking', exact: true }).click();
  const dialog = page.getByRole('dialog', { name: 'Cancel this booking?' });
  await dialog.getByRole('button', { name: 'Confirm cancellation' }).click();
  await expect(page.getByText('Cancelled', { exact: true })).toBeVisible();
  await page.getByRole('link', { name: 'Booking history', exact: true }).click();
  await expect(page.getByText('Cancelled', { exact: true })).toBeVisible();
});

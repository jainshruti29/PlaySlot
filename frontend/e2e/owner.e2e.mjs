import { randomUUID } from 'node:crypto';
import { expect, test } from '@playwright/test';
import { activateWithKeyboard, checkAccessibility } from './accessibility.mjs';
import { expectNoPageOverflow, openWorkspacePage } from './responsive.mjs';

const date = process.env.PLAYSLOT_E2E_DATE;
const fixtureBackend = process.env.BACKEND_PROXY_TARGET;
const venueName = 'Playwright Owner Racquet Club';
const courtName = 'Owner Court One';
const admin = {
  email: process.env.PLAYSLOT_E2E_ADMIN_EMAIL,
  password: process.env.PLAYSLOT_E2E_ADMIN_PASSWORD,
};
const otherOwner = {
  email: process.env.PLAYSLOT_E2E_OTHER_EMAIL,
  password: process.env.PLAYSLOT_E2E_OTHER_PASSWORD,
};
const keys = () => ({ 'Idempotency-Key': randomUUID() });
const bearer = (token) => ({ Authorization: 'Bearer ' + token });

function newAccount() {
  return { email: randomUUID() + '@example.test', password: 'Fixture-' + randomUUID() };
}

async function fillCredentials(page, account) {
  await page.getByRole('textbox', { name: 'Email', exact: true }).fill(account.email);
  await page.getByLabel(/^Password/).fill(account.password);
}

async function login(page, account) {
  if (new URL(page.url()).pathname !== '/login') {
    await page.goto('/login', { waitUntil: 'domcontentloaded' });
  }
  await fillCredentials(page, account);
  const response = page.waitForResponse(
    (result) => result.url().endsWith('/api/v1/auth/login') && result.request().method() === 'POST',
  );
  await page.getByRole('button', { name: 'Sign in', exact: true }).click();
  const result = await response;
  expect(result.ok()).toBeTruthy();
  await expect(page.getByRole('button', { name: 'Sign out' })).toBeVisible();
  return (await result.json()).accessToken;
}

async function mutation(page, path, method, action, status) {
  const response = page.waitForResponse(
    (result) => new URL(result.url()).pathname === path && result.request().method() === method,
  );
  await action();
  const result = await response;
  expect(result.status(), path).toBe(status);
  return result;
}

test('owner configures and publishes a reviewed venue and manages its private calendar', async ({
  page,
  browser,
  request,
}) => {
  const account = newAccount();
  const other = await request.post(new URL('/api/v1/auth/login', fixtureBackend).href, {
    data: otherOwner,
  });
  expect(other.ok()).toBeTruthy();
  const otherHeaders = bearer((await other.json()).accessToken);
  const otherDraft = await request.post('/api/v1/venues', {
    headers: { ...otherHeaders, ...keys() },
    timeout: 60000,
    data: {
      name: 'Other Owner Private Draft',
      address: {
        line1: '2 Court Road',
        locality: 'Bengaluru',
        region: 'Karnataka',
        postalCode: '560001',
        countryCode: 'IN',
      },
      latitude: 12.9716,
      longitude: 77.5946,
      venueTimeZone: 'Asia/Kolkata',
    },
  });
  expect(otherDraft.status()).toBe(201);
  await page.goto('/register', { waitUntil: 'domcontentloaded' });
  await fillCredentials(page, account);
  await page.getByRole('button', { name: 'Create your account' }).click();
  await expect(page.getByRole('heading', { name: 'Sign in' })).toBeVisible();
  const ownerToken = await login(page, account);
  await openWorkspacePage(page, 'Venues');
  const application = await mutation(
    page,
    '/api/v1/partner/onboarding',
    'POST',
    () => page.getByRole('button', { name: 'Apply to manage venues' }).click(),
    202,
  );
  const applicant = (await application.json()).applicantId;
  await expect(page.getByText('Application status: pending.')).toBeVisible();

  const { baseURL, viewport, hasTouch } = test.info().project.use;
  const adminPage = await browser.newPage({ baseURL, viewport, hasTouch });
  const adminToken = await login(adminPage, admin);
  const approval = await request.post(
    '/api/v1/admin/owner-applications/' + applicant + '/decisions',
    {
      headers: bearer(adminToken),
      data: { action: 'APPROVE', reasonCode: 'FIXTURE_VERIFIED' },
    },
  );
  expect(approval.status()).toBe(200);
  await page.getByRole('button', { name: 'Check approval again' }).click();
  await expect(page.getByRole('heading', { name: 'Create a venue draft' })).toBeVisible();
  await checkAccessibility(page, 'Owner venue draft form');
  await expectNoPageOverflow(page);

  for (const [label, value] of [
    ['Venue name', venueName],
    ['Address line 1', '1 Court Road'],
    ['City or locality', 'Bengaluru'],
    ['State or region', 'Karnataka'],
    ['Postal code', '560001'],
    ['Latitude', '12.9716'],
    ['Longitude', '77.5946'],
  ]) {
    await page.getByLabel(new RegExp('^' + label)).fill(value);
  }
  const created = await mutation(
    page,
    '/api/v1/venues',
    'POST',
    () => page.getByRole('button', { name: 'Create venue draft' }).click(),
    201,
  );
  const venueId = (await created.json()).venueId;
  const partner = '/api/v1/partner/venues/' + venueId;
  const publicVenue = '/api/v1/venues/' + venueId;
  await expect(page.getByRole('heading', { name: venueName })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Publish venue' })).toHaveCount(0);
  expect((await request.get(publicVenue)).status()).toBe(404);

  await activateWithKeyboard(page, page.getByRole('button', { name: 'Courts & sports' }));
  await page.getByLabel(/^Resource name/).fill(courtName);
  await checkAccessibility(page, 'Court and sport setup');
  await page.getByRole('checkbox', { name: 'Tennis' }).check();
  const court = await mutation(
    page,
    publicVenue + '/courts',
    'POST',
    () => page.getByRole('button', { name: 'Add resource' }).click(),
    201,
  );
  const {
    courtId,
    sportIds: [sportId],
  } = await court.json();
  await expect(page.getByRole('heading', { name: courtName })).toBeVisible();

  await activateWithKeyboard(page, page.getByRole('button', { name: 'Operating hours' }));
  await page.getByLabel(/^Effective from/).fill(date);
  await page.getByRole('combobox', { name: /^Day\b/ }).click();
  const weekday = new Intl.DateTimeFormat('en', { weekday: 'long', timeZone: 'UTC' }).format(
    new Date(date + 'T12:00:00Z'),
  );
  await page.getByRole('option', { name: weekday, exact: true }).click();
  await expect(page.getByRole('listbox', { includeHidden: true })).toBeHidden();
  await page.getByLabel(/^Opens/).fill('09:00');
  await page.getByLabel(/^Closes/).fill('11:00');
  await checkAccessibility(page, 'Weekly operating hours');
  await mutation(
    page,
    partner + '/hours',
    'POST',
    () => page.getByRole('button', { name: 'Save weekly hours' }).click(),
    201,
  );

  const rate = await request.put(
    partner + '/courts/' + courtId + '/price-rules/' + sportId + '/' + date,
    {
      headers: bearer(ownerToken),
      data: { durationMinutes: 60, basePaise: 27500 },
    },
  );
  expect(rate.status()).toBe(200);

  await page.getByRole('button', { name: 'Details', exact: true }).click();
  await page.getByRole('button', { name: 'Submit for review' }).click();
  await expect(page.getByText('in review', { exact: true })).toBeVisible();
  expect((await request.get(publicVenue)).status()).toBe(404);

  await openWorkspacePage(adminPage, 'Administration');
  await adminPage.getByRole('button', { name: 'Venues', exact: true }).click();
  await adminPage.getByRole('button', { name: 'Review ' + venueName }).click();
  await adminPage.getByRole('textbox', { name: 'Reason code' }).fill('FIXTURE_VERIFIED');
  await adminPage.getByRole('button', { name: 'Approve venue' }).click();
  await expect(adminPage.getByText('Decision recorded.')).toBeVisible();
  await expect(adminPage.getByText(/venue approved.*FIXTURE_VERIFIED/)).toBeVisible();
  await adminPage.close();

  await page.getByRole('button', { name: 'Refresh data' }).click();
  await page.getByRole('button', { name: 'Publish venue' }).click();
  await expect(page.getByText('published', { exact: true })).toBeVisible();
  expect((await request.get(publicVenue)).status()).toBe(200);

  const availability = async () => {
    const result = await request.get(publicVenue + '/availability', { params: { date, sportId } });
    expect(result.status()).toBe(200);
    return (await result.json()).courts[0].slots;
  };
  await expect
    .poll(async () => (await availability()).map((slot) => slot.pricePaise), {
      timeout: 30000,
    })
    .toEqual([27500, 27500]);

  await page.getByRole('button', { name: 'Calendar', exact: true }).click();
  await page.getByLabel(/^Start date/).fill(date);
  const calendar = page.getByRole('table', { name: courtName });
  const available = calendar.getByRole('button', { name: /^Block Owner Court One/ });
  await expect(available).toHaveCount(2);
  await activateWithKeyboard(page, available.first());
  const reason = page.getByRole('textbox', { name: 'Reason', exact: true });
  await expect(reason).toBeFocused();
  await activateWithKeyboard(page, page.getByRole('button', { name: 'Cancel', exact: true }));
  await expect(available.first()).toBeFocused();
  await activateWithKeyboard(page, available.first());
  await expect(reason).toBeFocused();
  await checkAccessibility(page, 'Owner calendar and block form');
  await page.getByLabel(/^Reason/).fill('Court maintenance');
  await page.getByRole('button', { name: 'Confirm block' }).click();
  await expect(calendar.getByText('Blocked', { exact: true })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Booking calendar' })).toBeFocused();
  expect(await availability()).toHaveLength(1);
  await page.getByRole('button', { name: 'Remove block' }).click();
  await expect(available).toHaveCount(2);
  const [slot] = await availability();

  const customer = newAccount();
  expect((await request.post('/api/v1/auth/register', { data: customer })).status()).toBe(202);
  const signIn = await request.post('/api/v1/auth/login', { data: customer });
  expect(signIn.ok()).toBeTruthy();
  const customerHeaders = bearer((await signIn.json()).accessToken);
  const quote = await request.post('/api/v1/booking-quotes', {
    headers: { ...customerHeaders, ...keys() },
    data: { courtId, sportId, slotIds: [slot.slotId] },
  });
  expect(quote.status()).toBe(201);
  const hold = await request.post('/api/v1/bookings', {
    headers: { ...customerHeaders, ...keys() },
    data: { quoteId: (await quote.json()).quoteId },
  });
  expect(hold.status()).toBe(201);
  const { bookingId } = await hold.json();
  await page.getByRole('button', { name: 'Details', exact: true }).click();
  await page.getByRole('button', { name: 'Calendar', exact: true }).click();
  await page.getByLabel(/^Start date/).fill(date);
  await expect(calendar.getByText('Held', { exact: true })).toBeVisible();
  await expect(available).toHaveCount(1);
  await checkAccessibility(page, 'Owner calendar with an active hold');
  await expectNoPageOverflow(page);

  const reservation = partner + '/reservations/' + bookingId;
  const ownerRead = await request.get(reservation, { headers: bearer(ownerToken) });
  expect(ownerRead.status()).toBe(200);
  expect((await ownerRead.json()).bookingId).toBe(bookingId);
  for (const path of [
    partner,
    partner + '/calendar?date=' + date,
    partner + '/reservations',
    reservation,
  ]) {
    expect((await request.get(path, { headers: otherHeaders })).status(), path).toBe(404);
  }
  const foreignBlock = await request.post(partner + '/closures', {
    headers: otherHeaders,
    data: { courtId, startsAt: slot.startsAt, endsAt: slot.endsAt, reason: 'Foreign maintenance' },
  });
  expect(foreignBlock.status()).toBe(404);
});

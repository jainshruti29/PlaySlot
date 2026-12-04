// @vitest-environment jsdom
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router';
import { afterEach, expect, it, vi } from 'vitest';
import { BookingDetailsPage, BookingHistoryPage, CheckoutPage } from './BookingPages';

vi.mock('../auth/session', () => ({
  session: {
    authorized: (call: (token: string) => unknown) => call('fixture'),
  },
  useSession: () => ({ profile: { accountId: 'customer' } }),
}));

const id = (suffix: number) => `00000000-0000-0000-0000-${String(suffix).padStart(12, '0')}`;
const start = '2099-04-10T08:00:00Z';
const end = '2099-04-10T09:00:00Z';
const waitForUi = { timeout: 10000 };

function quote() {
  return {
    quoteId: id(1),
    courtId: id(2),
    sportId: id(3),
    slotIds: [id(4)],
    amountPaise: 47525,
    currency: 'INR',
    expiresAt: new Date(Date.now() + 300000).toISOString(),
    venueTimeZone: 'Asia/Kolkata',
    lines: [{ slotId: id(4), startsAt: start, endsAt: end, amountPaise: 47525 }],
  };
}

function booking(expiresAt: string | null, status = 'PENDING_PAYMENT', bookingId = id(5)) {
  return {
    bookingId,
    courtId: id(2),
    sportId: id(3),
    slotIds: [id(4)],
    startsAt: start,
    endsAt: end,
    holdExpiresAt: expiresAt,
    venueTimeZone: 'Asia/Kolkata',
    totalPaise: 47525,
    currency: 'INR',
    status,
  };
}

function mount(path: string, reply: (url: URL, request?: RequestInit) => Response) {
  const fetcher = vi.fn(async (input: string, options?: RequestInit) =>
    reply(new URL(input, 'http://playslot.test'), options),
  );
  vi.stubGlobal('fetch', fetcher);
  render(
    <QueryClientProvider
      client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}
    >
      <MemoryRouter initialEntries={[path]}>
        <Routes>
          <Route path="/checkout" element={<CheckoutPage />} />
          <Route path="/bookings" element={<BookingHistoryPage />} />
          <Route path="/bookings/:bookingId" element={<BookingDetailsPage />} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  );
  return { fetcher, user: userEvent.setup() };
}

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const checkout = `/checkout?venue=${id(8)}&court=${id(2)}&sport=${id(3)}&slot=${id(4)}`;

it('uses the server price and hold deadline after placing the reservation', async () => {
  const hold = booking(new Date(Date.now() + 124000).toISOString());
  const { user, fetcher } = mount(checkout, (url) =>
    Response.json(url.pathname.endsWith('/booking-quotes') ? quote() : hold),
  );

  expect(await screen.findByRole('heading', { name: 'Price breakdown' }, waitForUi)).toBeTruthy();
  expect(screen.getAllByText('₹475.25')).toHaveLength(2);
  await user.click(screen.getByRole('button', { name: 'Reserve sessions' }));
  expect(await screen.findByRole('heading', { name: 'Booking status' }, waitForUi)).toBeTruthy();
  expect(screen.getByText('Pending payment')).toBeTruthy();
  const timer = await screen.findByRole('timer', undefined, waitForUi);
  const [minutes, seconds] = (timer.textContent ?? '').split(':').map(Number);
  const expected = Math.ceil((Date.parse(hold.holdExpiresAt!) - Date.now()) / 1000);
  expect(Math.abs(minutes * 60 + seconds - expected)).toBeLessThanOrEqual(2);
  const sent = fetcher.mock.calls.find(
    ([url, request]) => url.endsWith('/bookings') && request?.method === 'POST',
  );
  expect(new Headers(sent?.[1]?.headers).get('Idempotency-Key')).toBe(id(1));
  expect(JSON.parse(String(sent?.[1]?.body))).toEqual({ quoteId: id(1) });
}, 15000);

it('shows a conflict with a return path and no duplicate hold action', async () => {
  const { user } = mount(checkout, (url) =>
    url.pathname.endsWith('/booking-quotes')
      ? Response.json(quote())
      : Response.json({ code: 'SLOT_UNAVAILABLE' }, { status: 409 }),
  );
  await user.click(await screen.findByRole('button', { name: 'Reserve sessions' }, waitForUi));
  expect(await screen.findByText(/A session was taken/, undefined, waitForUi)).toBeTruthy();
  expect(screen.getByRole('link', { name: 'Back to sessions' }).getAttribute('href')).toBe(
    `/discover/venues/${id(8)}`,
  );
  expect(screen.queryByRole('button', { name: 'Reserve sessions' })).toBeNull();
}, 15000);

it('shows an expired deadline before the booking status is updated', async () => {
  mount(`/bookings/${id(5)}`, () => Response.json(booking('2020-01-01T00:00:00Z')));
  expect(await screen.findByText(/The hold deadline passed/, undefined, waitForUi)).toBeTruthy();
  expect(screen.queryByRole('timer')).toBeNull();
}, 15000);

it('loads the next page of booking history using the server cursor', async () => {
  const { user } = mount('/bookings', (url) => {
    const second = url.searchParams.get('cursor') === 'next-page';
    return Response.json({
      items: [booking(null, second ? 'CANCELLED' : 'CONFIRMED', id(second ? 6 : 5))],
      nextCursor: second ? null : 'next-page',
      asOf: start,
    });
  });
  expect(await screen.findByText('Confirmed', undefined, waitForUi)).toBeTruthy();
  await user.click(screen.getByRole('button', { name: 'Load more bookings' }));
  expect(await screen.findByText('Cancelled', undefined, waitForUi)).toBeTruthy();
  expect(screen.getAllByRole('link', { name: 'View booking' })).toHaveLength(2);
}, 15000);

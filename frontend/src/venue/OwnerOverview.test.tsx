// @vitest-environment jsdom
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, render, screen, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { ApiError } from '../api/client';
import OwnerOverview from './OwnerOverview';
import { venueApi, type OwnerDashboard } from './venueApi';

vi.mock('./venueApi', () => ({ venueApi: { dashboard: vi.fn() } }));

afterEach(() => {
  cleanup();
  vi.resetAllMocks();
});

it('shows the selected venue metrics and clears them when another venue is denied', async () => {
  const data: OwnerDashboard = {
    timeZone: 'Asia/Kolkata',
    fromDate: '2026-12-05',
    untilDateExclusive: '2026-12-12',
    asOf: '2026-12-05T06:00:00Z',
    currency: 'INR',
    bookedSlots: 1,
    bookableSlots: 2,
    grossBookingValuePaise: '150050',
    courts: [
      {
        courtId: 'court-a',
        name: 'Centre Court',
        reservations: 1,
        bookedSlots: 1,
        bookableSlots: 2,
        grossBookingValuePaise: '150050',
      },
    ],
    upcoming: [
      {
        bookingId: 'booking-a',
        courtName: 'Centre Court',
        startsAt: '2026-12-06T06:00:00Z',
        endsAt: '2026-12-06T07:00:00Z',
        channel: 'CUSTOMER',
      },
    ],
  };
  vi.mocked(venueApi.dashboard).mockImplementation(async (id) => {
    if (id === 'venue-a') return data;
    throw new ApiError({
      kind: 'http',
      code: 'RESOURCE_NOT_FOUND',
      message: 'Not found',
      status: 404,
    });
  });
  const client = new QueryClient();
  const view = (venueId: string) => (
    <QueryClientProvider client={client}>
      <OwnerOverview actor="owner-a" venueId={venueId} />
    </QueryClientProvider>
  );
  const { rerender } = render(view('venue-a'));
  const activity = await screen.findByRole('table', { name: 'Court activity' });
  expect(within(activity).getByText('Centre Court')).toBeTruthy();
  expect(within(activity).getByText('50% (1/2 slots)')).toBeTruthy();
  expect(within(activity).getByText('₹1,500.50')).toBeTruthy();
  expect(screen.getByText(/Centre Court · Online/)).toBeTruthy();

  rerender(view('venue-b'));
  expect((await screen.findByRole('alert')).textContent).toContain(
    'The overview is available to venue owners.',
  );
  expect(screen.queryByText(/Centre Court/)).toBeNull();
});

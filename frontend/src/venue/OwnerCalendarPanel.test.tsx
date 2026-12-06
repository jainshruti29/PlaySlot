// @vitest-environment jsdom
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import OwnerCalendarPanel from './OwnerCalendarPanel';
import { venueApi, type OwnerCalendar, type Venue } from './venueApi';

vi.mock('./venueApi', () => ({
  venueApi: { calendar: vi.fn(), closure: vi.fn(), cancelClosure: vi.fn() },
}));
afterEach(cleanup);

it('renders inventory states and sends a court-scoped block before refreshing', async () => {
  const statuses = ['AVAILABLE', 'HELD', 'BOOKED', 'BLOCKED'] as const;
  const sessions = statuses.map((status, index) => ({
    slotId: `slot-${index}`,
    date: '2030-01-02',
    startsAt: `2030-01-02T1${index}:00:00Z`,
    endsAt: `2030-01-02T1${index + 1}:00:00Z`,
    status,
    canBlock: status === 'AVAILABLE',
  }));
  const data: OwnerCalendar = {
    date: '2030-01-02',
    days: 1,
    timeZone: 'UTC',
    courts: [{ courtId: 'court-a', name: 'Court A', sessions }],
    blocks: [],
  };
  vi.mocked(venueApi.calendar).mockResolvedValue(data);
  vi.mocked(venueApi.closure).mockResolvedValue({ id: 'fixture' });
  const venue = { venueId: 'venue-a', venueTimeZone: 'UTC' } as Venue;
  render(
    <QueryClientProvider client={new QueryClient()}>
      <OwnerCalendarPanel venue={venue} actor="owner-a" />
    </QueryClientProvider>,
  );
  expect(await screen.findByText('Available')).toBeTruthy();
  expect(screen.getByText('Held')).toBeTruthy();
  expect(screen.getByText('Booked')).toBeTruthy();
  expect(screen.getByText('Blocked')).toBeTruthy();
  fireEvent.click(screen.getByRole('button', { name: /Block Court A/ }));
  fireEvent.change(screen.getByRole('textbox', { name: 'Reason' }), {
    target: { value: 'Maintenance' },
  });
  fireEvent.click(screen.getByRole('button', { name: 'Confirm block' }));
  await waitFor(() =>
    expect(venueApi.closure).toHaveBeenCalledWith('venue-a', {
      courtId: 'court-a',
      startsAt: sessions[0].startsAt,
      endsAt: sessions[0].endsAt,
      reason: 'Maintenance',
    }),
  );
  await waitFor(() => expect(venueApi.calendar).toHaveBeenCalledTimes(2));
});

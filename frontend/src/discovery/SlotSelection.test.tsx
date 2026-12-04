// @vitest-environment jsdom
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, expect, it, vi } from 'vitest';
import SlotSelection from './SlotSelection';

const id = (suffix: number) => `00000000-0000-0000-0000-${String(suffix).padStart(12, '0')}`;
const day = '2099-04-10';
const courts = [
  { courtId: id(1), name: 'Centre Court', sports: ['Tennis'] },
  { courtId: id(2), name: 'East Court', sports: ['Tennis'] },
];

function slot(index: number, hour: number, amount: number | null = 55025) {
  return {
    slotId: id(index),
    startsAt: `${day}T${String(hour).padStart(2, '0')}:00:00Z`,
    endsAt: `${day}T${String(hour + 1).padStart(2, '0')}:00:00Z`,
    durationMinutes: 60,
    pricePaise: amount,
    available: true,
    status: 'AVAILABLE',
    sportIds: [id(9)],
  };
}

const cells = [slot(3, 8), slot(4, 9), slot(5, 11), slot(6, 12, null)];

function mount(read: (url: URL) => unknown[]) {
  const request = vi.fn((input: string) => {
    const url = new URL(input, 'http://playslot.test');
    return Promise.resolve(
      Response.json(
        url.pathname.endsWith('/sports') ? [{ id: id(9), name: 'Tennis' }] : { courts: read(url) },
      ),
    );
  });
  vi.stubGlobal('fetch', request);
  const onCheckout = vi.fn();
  render(
    <QueryClientProvider
      client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}
    >
      <SlotSelection venueId={id(8)} zone="Asia/Kolkata" courts={courts} onCheckout={onCheckout} />
    </QueryClientProvider>,
  );
  fireEvent.change(screen.getByLabelText('Date'), { target: { value: day } });
  return { user: userEvent.setup(), onCheckout };
}

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

it('allows consecutive sessions on one court and rechecks before continuing', async () => {
  const read = vi.fn((url: URL) =>
    url.searchParams.get('date') === day
      ? [
          { courtId: id(1), slots: cells },
          { courtId: id(2), slots: [slot(7, 10)] },
        ]
      : [],
  );
  const { user, onCheckout } = mount(read);
  const court = (await screen.findByRole('heading', { name: 'Centre Court' })).parentElement!;
  const [first, second, gap, unpriced] = within(court).getAllByRole('button');
  expect((unpriced as HTMLButtonElement).disabled).toBe(true);
  await user.click(first);
  await user.click(gap);
  expect(screen.getByText('Choose consecutive sessions on one court.')).toBeTruthy();
  await user.click(second);
  const east = screen.getByRole('heading', { name: 'East Court' }).parentElement!;
  await user.click(within(east).getByRole('button'));
  expect(screen.getByText('Clear your selection before choosing another court.')).toBeTruthy();
  expect(first.getAttribute('aria-pressed')).toBe('true');
  expect(screen.getByText(/1,100\.50 indicative total/)).toBeTruthy();
  const before = read.mock.calls.length;
  await user.click(screen.getByRole('button', { name: 'Continue to checkout' }));
  await waitFor(() => expect(onCheckout).toHaveBeenCalledWith(id(1), id(9), [id(3), id(4)]));
  expect(read.mock.calls.length).toBe(before + 1);
  expect(read.mock.calls.at(-1)?.[0].searchParams.get('sportId')).toBe(id(9));
});

it('requires a new confirmation for changed pricing and clears a lost slot', async () => {
  let current = cells;
  const { user } = mount((url) =>
    url.searchParams.get('date') === day ? [{ courtId: id(1), slots: current }] : [],
  );
  const court = (await screen.findByRole('heading', { name: 'Centre Court' })).parentElement!;
  await user.click(within(court).getAllByRole('button')[0]);
  current = [slot(3, 8, 60000), ...cells.slice(1)];
  await user.click(screen.getByRole('button', { name: 'Continue to checkout' }));
  expect(await screen.findByText(/The price changed/)).toBeTruthy();
  expect(screen.getByText(/600\.00 indicative total/)).toBeTruthy();
  current = [];
  await user.click(screen.getByRole('button', { name: 'Continue to checkout' }));
  expect(await screen.findByText(/Some selected sessions are no longer available/)).toBeTruthy();
  expect(screen.queryByRole('heading', { name: 'Your selection' })).toBeNull();
});

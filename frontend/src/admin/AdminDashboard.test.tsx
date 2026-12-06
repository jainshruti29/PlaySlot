// @vitest-environment jsdom
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { useSession } from '../auth/session';
import AdminDashboard from './AdminDashboard';
import { adminDashboardApi } from './adminDashboardApi';

vi.mock('../auth/session', () => ({ useSession: vi.fn() }));
vi.mock('./adminDashboardApi', () => ({ adminDashboardApi: { summary: vi.fn(), page: vi.fn() } }));

afterEach(() => {
  cleanup();
  vi.resetAllMocks();
});

function renderDashboard(role: 'CUSTOMER' | 'ADMIN') {
  vi.mocked(useSession).mockReturnValue({
    profile: { accountId: 'fixture-user', platformRoles: [role] },
  } as ReturnType<typeof useSession>);
  render(
    <QueryClientProvider client={new QueryClient()}>
      <AdminDashboard />
    </QueryClientProvider>,
  );
}

it('shows administrator counts and fetches only the selected record page', async () => {
  vi.mocked(adminDashboardApi.summary).mockResolvedValue({
    asOf: '2026-12-06T10:00:00Z',
    users: 12,
    activeUsers: 10,
    venues: 2,
    publishedVenues: 2,
    venuesInReview: 0,
    bookings: 8,
    confirmedBookings: 6,
    pendingBookings: 2,
    openPaymentFindings: 1,
    captureReviewCases: 1,
    expiredHoldsAwaitingRelease: 0,
    pendingCaptureEvents: 1,
    unresolvedRefunds: 2,
  });
  vi.mocked(adminDashboardApi.page).mockImplementation(async (section, page) => ({
    page,
    size: 20,
    hasNext: section === 'venues' && page === 0,
    items: [
      {
        recordId: 'fixture',
        label:
          section === 'venues' ? (page === 0 ? 'First venue' : 'Second venue') : 'RECONCILIATION',
        status: section === 'venues' ? 'APPROVED' : 'REFUND_STATE_MISMATCH',
        context: 'fixture',
        occurredAt: '2026-12-06T09:00:00Z',
        amountPaise: null,
      },
    ],
  }));
  renderDashboard('ADMIN');
  expect(await screen.findByText('10 active')).toBeTruthy();
  expect(await screen.findByText('First venue')).toBeTruthy();
  fireEvent.click(screen.getByRole('button', { name: 'Next' }));
  expect(await screen.findByText('Second venue')).toBeTruthy();
  expect(screen.queryByText('First venue')).toBeNull();
  fireEvent.click(screen.getByRole('button', { name: 'Payment exceptions' }));
  expect(await screen.findByText('refund state mismatch')).toBeTruthy();
  expect(
    vi.mocked(adminDashboardApi.page).mock.calls.map(([section, page]) => [section, page]),
  ).toEqual([
    ['venues', 0],
    ['venues', 1],
    ['payment-exceptions', 0],
  ]);
});

it('does not request dashboard data for a customer', () => {
  renderDashboard('CUSTOMER');
  expect(screen.getByRole('alert').textContent).toContain('Administrator access is required');
  expect(adminDashboardApi.summary).not.toHaveBeenCalled();
  expect(adminDashboardApi.page).not.toHaveBeenCalled();
});

import { apiClient } from '../api/client';
import { session } from '../auth/session';

export type AdminSection = 'venues' | 'bookings' | 'payment-exceptions';

export interface AdminSummary {
  asOf: string;
  users: number;
  activeUsers: number;
  venues: number;
  publishedVenues: number;
  venuesInReview: number;
  bookings: number;
  confirmedBookings: number;
  pendingBookings: number;
  openPaymentFindings: number;
  captureReviewCases: number;
  expiredHoldsAwaitingRelease: number;
  pendingCaptureEvents: number;
  unresolvedRefunds: number;
}

export interface AdminPage {
  items: {
    recordId: string | null;
    label: string;
    status: string;
    context: string;
    occurredAt: string;
    amountPaise: number | null;
  }[];
  page: number;
  size: number;
  hasNext: boolean;
}

function read<T>(path: string, signal: AbortSignal, query?: { page: number; size: number }) {
  return session.authorized((token) =>
    apiClient.request('/admin/dashboard' + path, {
      signal,
      query,
      headers: { Authorization: `Bearer ${token}` },
      decode(value: unknown) {
        if (!value || typeof value !== 'object' || Array.isArray(value)) {
          throw new Error('Expected a dashboard response.');
        }
        return value as T;
      },
    }),
  );
}

export const adminDashboardApi = {
  summary: (signal: AbortSignal) => read<AdminSummary>('', signal),
  page: (section: AdminSection, page: number, signal: AbortSignal) =>
    read<AdminPage>('/' + section, signal, { page, size: 20 }),
};

import { apiClient } from '../api/client';
import { session } from '../auth/session';

export interface Selection {
  courtId: string;
  sportId: string;
  slotIds: string[];
}

interface PriceLine {
  slotId: string;
  startsAt: string;
  endsAt: string;
  amountPaise: number;
}

interface Quote extends Selection {
  quoteId: string;
  expiresAt: string;
  amountPaise: number;
  currency: 'INR';
  venueTimeZone: string;
  lines: PriceLine[];
}

const statuses = ['PENDING_PAYMENT', 'CONFIRMED', 'EXPIRED', 'CANCELLED', 'COMPLETED'] as const;
export type BookingStatus = (typeof statuses)[number];

export interface Booking extends Selection {
  bookingId: string;
  status: BookingStatus;
  startsAt: string;
  endsAt: string;
  holdExpiresAt: string | null;
  venueTimeZone: string;
  totalPaise: number;
}

function object(value: unknown): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value))
    throw new Error('Expected object.');
  return value as Record<string, unknown>;
}

export function isId(value: unknown): value is string {
  return typeof value === 'string' && /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i.test(value);
}

function id(value: unknown) {
  if (!isId(value)) throw new Error('Invalid identifier.');
  return value;
}

function instant(value: unknown) {
  if (typeof value !== 'string' || !value.endsWith('Z') || !Number.isFinite(Date.parse(value)))
    throw new Error('Invalid UTC timestamp.');
  return value;
}

function amount(value: unknown) {
  if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < 0)
    throw new Error('Invalid amount.');
  return value;
}

function zone(value: unknown) {
  if (typeof value !== 'string' || !value) throw new Error('Invalid timezone.');
  new Intl.DateTimeFormat('en-IN', { timeZone: value });
  return value;
}

function selection(value: Record<string, unknown>): Selection {
  if (!Array.isArray(value.slotIds) || !value.slotIds.length) throw new Error('Missing sessions.');
  return {
    courtId: id(value.courtId),
    sportId: id(value.sportId),
    slotIds: value.slotIds.map(id),
  };
}

function decodeQuote(value: unknown): Quote {
  const row = object(value);
  if (!Array.isArray(row.lines) || row.currency !== 'INR') throw new Error('Invalid quote.');
  const chosen = selection(row);
  const lines = row.lines.map((value) => {
    const line = object(value);
    return {
      slotId: id(line.slotId),
      startsAt: instant(line.startsAt),
      endsAt: instant(line.endsAt),
      amountPaise: amount(line.amountPaise),
    };
  });
  const total = amount(row.amountPaise);
  if (
    lines.length !== chosen.slotIds.length ||
    lines.some((line, index) => line.slotId !== chosen.slotIds[index]) ||
    lines.reduce((sum, line) => sum + line.amountPaise, 0) !== total
  )
    throw new Error('Inconsistent quote.');
  return {
    ...chosen,
    quoteId: id(row.quoteId),
    expiresAt: instant(row.expiresAt),
    amountPaise: total,
    currency: row.currency,
    venueTimeZone: zone(row.venueTimeZone),
    lines,
  };
}

function decodeBooking(value: unknown): Booking {
  const row = object(value);
  const status = statuses.find((status) => row.status === status);
  const holdExpiresAt = row.holdExpiresAt === null ? null : instant(row.holdExpiresAt);
  if (!status || (status === 'PENDING_PAYMENT' && !holdExpiresAt) || row.currency !== 'INR')
    throw new Error('Invalid booking.');
  return {
    ...selection(row),
    bookingId: id(row.bookingId),
    status,
    startsAt: instant(row.startsAt),
    endsAt: instant(row.endsAt),
    holdExpiresAt,
    venueTimeZone: zone(row.venueTimeZone),
    totalPaise: amount(row.totalPaise),
  };
}

function decodePage(value: unknown) {
  const row = object(value);
  if (!Array.isArray(row.items) || (row.nextCursor !== null && typeof row.nextCursor !== 'string'))
    throw new Error('Invalid booking history.');
  return {
    items: row.items.map(decodeBooking),
    nextCursor: row.nextCursor,
    asOf: instant(row.asOf),
  };
}

function headers(token: string, key?: string): HeadersInit {
  return key
    ? { Authorization: `Bearer ${token}`, 'Idempotency-Key': key }
    : { Authorization: `Bearer ${token}` };
}

export const bookingApi = {
  quote(input: Selection, key: string, signal: AbortSignal) {
    return session.authorized((token) =>
      apiClient.request('/booking-quotes', {
        method: 'POST',
        body: input,
        headers: headers(token, key),
        signal,
        timeoutMs: 15000,
        decode: decodeQuote,
      }),
    );
  },
  reserve(quoteId: string) {
    // One logical reservation per immutable quote, including network and authentication retries.
    return session.authorized((token) =>
      apiClient.request('/bookings', {
        method: 'POST',
        body: { quoteId },
        headers: headers(token, quoteId),
        timeoutMs: 15000,
        decode: decodeBooking,
      }),
    );
  },
  detail(bookingId: string, signal: AbortSignal) {
    return session.authorized((token) =>
      apiClient.request(`/bookings/${bookingId}`, {
        headers: headers(token),
        signal,
        decode: decodeBooking,
      }),
    );
  },
  cancel(bookingId: string) {
    return session.authorized((token) =>
      apiClient.request(`/bookings/${bookingId}/cancellations`, {
        method: 'POST',
        body: { reasonCode: 'CUSTOMER_REQUEST' },
        headers: headers(token, `customer-cancel-${bookingId}`),
        decode: (value) => decodeBooking(object(value).booking),
      }),
    );
  },
  history(cursor: string | undefined, signal: AbortSignal) {
    return session.authorized((token) =>
      apiClient.request('/bookings', {
        headers: headers(token),
        query: { cursor },
        signal,
        decode: decodePage,
      }),
    );
  },
};

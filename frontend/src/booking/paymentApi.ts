import { apiClient } from '../api/client';
import { session } from '../auth/session';
import { isId } from './bookingApi';

const states = ['ORDER_PENDING', 'ORDER_READY', 'ORDER_UNKNOWN', 'CAPTURED', 'FAILED'] as const;

export interface PaymentOrder {
  paymentId: string;
  status: (typeof states)[number];
  amountPaise: number;
  currency: 'INR';
  checkout?: { providerOrderId: string; checkoutKeyId: string };
}

function record(value: unknown): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value))
    throw new Error('Expected object.');
  return value as Record<string, unknown>;
}

function decode(value: unknown, bookingId: string, paymentId?: string): PaymentOrder {
  const row = record(value);
  const status = states.find((value) => value === row.status);
  if (
    !status ||
    !isId(row.paymentId) ||
    (paymentId && row.paymentId !== paymentId) ||
    row.bookingId !== bookingId ||
    row.currency !== 'INR' ||
    typeof row.amountPaise !== 'number' ||
    !Number.isSafeInteger(row.amountPaise) ||
    row.amountPaise < 100
  )
    throw new Error('Invalid payment order.');

  let checkout: PaymentOrder['checkout'];
  if (row.checkout != null) {
    const { providerOrderId, checkoutKeyId } = record(row.checkout);
    if (
      status !== 'ORDER_READY' ||
      typeof providerOrderId !== 'string' ||
      !/^order_[A-Za-z0-9]+$/.test(providerOrderId) ||
      typeof checkoutKeyId !== 'string' ||
      !/^rzp_test_[A-Za-z0-9]+$/.test(checkoutKeyId)
    )
      throw new Error('Invalid sandbox checkout.');
    checkout = { providerOrderId, checkoutKeyId };
  }
  return {
    paymentId: row.paymentId,
    status,
    amountPaise: row.amountPaise,
    currency: row.currency,
    checkout,
  };
}

export const paymentApi = {
  request(bookingId: string) {
    return session.authorized((token) =>
      apiClient.request(`/bookings/${bookingId}/payment-orders`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${token}`, 'Idempotency-Key': bookingId },
        decode: (value) => decode(value, bookingId),
        timeoutMs: 20000,
      }),
    );
  },
  read(bookingId: string, paymentId: string, signal: AbortSignal) {
    return session.authorized((token) =>
      apiClient.request(`/bookings/${bookingId}/payment-orders/${paymentId}`, {
        headers: { Authorization: `Bearer ${token}` },
        signal,
        decode: (value) => decode(value, bookingId, paymentId),
        timeoutMs: 10000,
      }),
    );
  },
};

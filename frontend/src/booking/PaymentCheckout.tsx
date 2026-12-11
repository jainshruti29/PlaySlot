import { useEffect, useRef, useState } from 'react';
import { Alert, Button, Stack } from '@mui/material';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { ApiError } from '../api/client';
import { isId } from './bookingApi';
import type { Booking } from './bookingApi';
import { paymentApi } from './paymentApi';
import { loadRazorpay } from './razorpayCheckout';

type Attempt = 'idle' | 'opening' | 'open' | 'submitted' | 'dismissed' | 'failed' | 'unavailable';

function savedOrder(key: string): { id: string; submitted: boolean } | undefined {
  try {
    const [id, submitted] = (sessionStorage.getItem(key) ?? '').split(':');
    if (isId(id)) return { id, submitted: submitted === 'submitted' };
  } catch {
    // Checkout still works when browser storage is unavailable.
  }
}

export default function PaymentCheckout({
  booking,
  actorId,
  onStatusChange,
  canPay,
}: {
  booking: Booking;
  actorId: string;
  onStatusChange: () => void;
  canPay: boolean;
}) {
  const storageKey = `playslot:payment:${actorId}:${booking.bookingId}`;
  const [paymentId, setPaymentId] = useState(() => savedOrder(storageKey)?.id);
  const [attempt, setAttempt] = useState<Attempt>(() =>
    savedOrder(storageKey)?.submitted ? 'submitted' : 'idle',
  );
  const [problem, setProblem] = useState('');
  const queryClient = useQueryClient();
  const pendingModal = useRef<(() => void) | undefined>(undefined);
  const alive = useRef(true);
  const busy = useRef(false);
  const payable = useRef(canPay);

  useEffect(() => {
    alive.current = true;
    return () => {
      alive.current = false;
      pendingModal.current?.();
    };
  }, []);

  useEffect(() => {
    payable.current = canPay;
    if (!canPay) pendingModal.current?.();
  }, [canPay]);
  const orderKey = ['payment-order', actorId, booking.bookingId, paymentId];
  const order = useQuery({
    queryKey: orderKey,
    queryFn: ({ signal }) => paymentApi.read(booking.bookingId, paymentId!, signal),
    enabled: Boolean(paymentId),
    refetchInterval: (query) => {
      const status = query.state.data?.status;
      return status === 'ORDER_PENDING' ||
        status === 'ORDER_UNKNOWN' ||
        (attempt === 'submitted' && status === 'ORDER_READY')
        ? 5000
        : false;
    },
  });

  function remember(id: string, submitted = false) {
    try {
      sessionStorage.setItem(storageKey, `${id}:${submitted ? 'submitted' : 'open'}`);
    } catch {
      // Component state keeps the current order when storage is unavailable.
    }
  }

  async function openCheckout() {
    if (busy.current || !canPay || attempt === 'submitted') return;
    busy.current = true;
    setAttempt('opening');
    setProblem('');
    try {
      const result = await paymentApi.request(booking.bookingId);
      if (!alive.current) return;
      setPaymentId(result.paymentId);
      remember(result.paymentId);
      queryClient.setQueryData(
        ['payment-order', actorId, booking.bookingId, result.paymentId],
        result,
      );

      if (result.status !== 'ORDER_READY' || !result.checkout) {
        setAttempt('idle');
        busy.current = false;
        return;
      }
      if (result.amountPaise !== booking.totalPaise) throw new Error('Payment amount mismatch.');

      const Razorpay = await loadRazorpay();
      if (!alive.current) return;
      if (
        !payable.current ||
        !booking.holdExpiresAt ||
        Date.parse(booking.holdExpiresAt) <= Date.now()
      ) {
        setAttempt('idle');
        busy.current = false;
        onStatusChange();
        return;
      }

      let settled = false;
      function complete(next: 'submitted' | 'dismissed' | 'failed') {
        if (settled || !alive.current) return;
        settled = true;
        busy.current = false;
        pendingModal.current = undefined;
        if (next === 'submitted') remember(result.paymentId, true);
        setAttempt(next);
        void queryClient.invalidateQueries({
          queryKey: ['payment-order', actorId, booking.bookingId, result.paymentId],
        });
        onStatusChange();
      }
      const modal = new Razorpay({
        key: result.checkout.checkoutKeyId,
        order_id: result.checkout.providerOrderId,
        amount: result.amountPaise,
        currency: result.currency,
        name: 'PlaySlot',
        handler: () => complete('submitted'),
        modal: { ondismiss: () => complete('dismissed') },
        retry: { enabled: false },
      });
      modal.on('payment.failed', () => complete('failed'));
      pendingModal.current = () => modal.close();
      setAttempt('open');
      modal.open();
    } catch (error) {
      if (!alive.current) return;
      pendingModal.current = undefined;
      busy.current = false;
      setAttempt('unavailable');
      setProblem(
        error instanceof ApiError && error.code === 'HOLD_NOT_PAYABLE'
          ? 'This booking hold can no longer be paid.'
          : error instanceof ApiError && error.status === 404
            ? 'Sandbox checkout is unavailable for this booking.'
            : 'Could not open checkout. Try again or refresh payment status.',
      );
      onStatusChange();
    }
  }

  const status = order.data?.status;
  const waiting = status === 'ORDER_PENDING' || status === 'ORDER_UNKNOWN';
  const captured = status === 'CAPTURED';
  const message = captured
    ? 'Payment captured. Check your booking status for confirmation.'
    : status === 'FAILED'
      ? 'The server reported that the payment order failed.'
      : attempt === 'submitted'
        ? 'Payment submitted. Waiting for server verification.'
        : waiting
          ? 'Payment order is pending. Check back for an update.'
          : attempt === 'dismissed'
            ? 'Checkout closed. You can try again while the hold is active.'
            : attempt === 'failed'
              ? 'Checkout reported a failed attempt. Check your payment status or try again.'
              : problem;

  return (
    <Stack component="section" spacing={1} className="booking-summary" aria-label="Payment">
      {message && (
        <Alert severity={captured ? 'success' : problem ? 'warning' : 'info'} role="status">
          {message}
        </Alert>
      )}
      {order.isError && <Alert severity="warning">Payment status could not be refreshed.</Alert>}
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1}>
        {canPay && !waiting && !captured && status !== 'FAILED' && attempt !== 'submitted' && (
          <Button
            variant="contained"
            onClick={() => void openCheckout()}
            disabled={attempt === 'opening' || attempt === 'open'}
          >
            {attempt === 'opening' ? 'Opening checkout…' : 'Pay with Razorpay'}
          </Button>
        )}
        {paymentId && (
          <Button
            disabled={order.isFetching}
            onClick={() => {
              void order.refetch();
              onStatusChange();
            }}
          >
            Refresh payment status
          </Button>
        )}
      </Stack>
    </Stack>
  );
}

import { useEffect, useRef, useState } from 'react';
import {
  Alert,
  Button,
  Chip,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  Stack,
  Typography,
} from '@mui/material';
import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router';
import { ApiError } from '../api/client';
import { useSession } from '../auth/session';
import { bookingApi, isId } from './bookingApi';
import type { Booking, BookingStatus, Selection } from './bookingApi';
import PaymentCheckout from './PaymentCheckout';

const labels: Record<BookingStatus, string> = {
  PENDING_PAYMENT: 'Pending payment',
  CONFIRMED: 'Confirmed',
  EXPIRED: 'Expired',
  CANCELLED: 'Cancelled',
  COMPLETED: 'Completed',
};

const rupees = new Intl.NumberFormat('en-IN', {
  style: 'currency',
  currency: 'INR',
  maximumFractionDigits: 0,
});

function money(paise: number) {
  const value = BigInt(paise);
  return `${rupees.format(value / 100n)}.${String(value % 100n).padStart(2, '0')}`;
}

function sessionTime(start: string, end: string, zone: string) {
  return new Intl.DateTimeFormat('en-IN', {
    timeZone: zone,
    dateStyle: 'medium',
    timeStyle: 'short',
  }).formatRange(new Date(start), new Date(end));
}

function useSecondsLeft(expiresAt?: string | null) {
  const [now, setNow] = useState(() => Date.now());

  useEffect(() => {
    if (!expiresAt) return;
    const tick = () => setNow(Date.now());
    tick();
    const timer = window.setInterval(tick, 1000);
    return () => window.clearInterval(timer);
  }, [expiresAt]);

  return expiresAt ? Math.max(0, Math.ceil((Date.parse(expiresAt) - now) / 1000)) : null;
}

function problem(error: unknown) {
  if (error instanceof ApiError) {
    if (error.code === 'SLOT_UNAVAILABLE')
      return 'A session was taken. Return to the venue and choose new sessions.';
    if (error.code === 'QUOTE_EXPIRED') return 'Your quote expired. Get a fresh price to continue.';
    if (error.code === 'QUOTE_ALREADY_USED')
      return 'This quote was used. Check your booking history.';
    if (error.status === 404) return 'This booking or selection is unavailable.';
    if (error.status === 403) return 'A customer account is required to use this page.';
  }
  return 'PlaySlot could not complete the request. Please try again.';
}

export function CheckoutPage() {
  const [params] = useSearchParams();
  const venue = params.get('venue');
  const courtId = params.get('court');
  const sportId = params.get('sport');
  const slotIds = params.getAll('slot');
  const back = isId(venue) ? `/discover/venues/${venue}` : '/';
  if (
    !isId(courtId) ||
    !isId(sportId) ||
    !slotIds.length ||
    slotIds.length > 48 ||
    new Set(slotIds).size !== slotIds.length ||
    slotIds.some((slot) => !isId(slot))
  ) {
    return (
      <section className="section-page">
        <h1>Checkout</h1>
        <p>Choose sessions to start a reservation.</p>
        <Button component={Link} to={back}>
          Choose sessions
        </Button>
      </section>
    );
  }
  return <Checkout key={params.toString()} input={{ courtId, sportId, slotIds }} back={back} />;
}

function Checkout({ input, back }: { input: Selection; back: string }) {
  const { profile } = useSession();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [quoteKey, setQuoteKey] = useState(() => crypto.randomUUID());
  const quote = useQuery({
    queryKey: ['checkout', profile?.accountId, quoteKey],
    queryFn: ({ signal }) => bookingApi.quote(input, quoteKey, signal),
    staleTime: Infinity,
    retry: false,
  });
  const offer = quote.data;
  const seconds = useSecondsLeft(offer?.expiresAt);
  const reserve = useMutation({
    mutationFn: bookingApi.reserve,
    onSuccess: (booking) => {
      queryClient.setQueryData(['booking', profile?.accountId, booking.bookingId], booking);
      void queryClient.invalidateQueries({ queryKey: ['booking-history', profile?.accountId] });
      void queryClient.invalidateQueries({ queryKey: ['availability'] });
      navigate(`/bookings/${booking.bookingId}`, { replace: true });
    },
  });
  const failure = reserve.error;
  const conflict = failure instanceof ApiError && failure.code === 'SLOT_UNAVAILABLE';
  const quoteExpired = failure instanceof ApiError && failure.code === 'QUOTE_EXPIRED';
  const retryHold =
    reserve.isError &&
    (!(failure instanceof ApiError) || failure.kind !== 'http' || (failure.status ?? 0) >= 500);
  const refreshQuote = () => {
    reserve.reset();
    setQuoteKey(crypto.randomUUID());
  };

  return (
    <section className="section-page" aria-labelledby="checkout-title">
      <h1 id="checkout-title">Checkout</h1>
      <Stack spacing={2} className="booking-summary">
        {quote.isPending && <p role="status">Checking sessions and pricing…</p>}
        {quote.isError && <Alert severity="error">{problem(quote.error)}</Alert>}
        {offer && (
          <>
            <Typography component="h2" variant="h6">
              Price breakdown
            </Typography>
            <ul className="booking-lines">
              {offer.lines.map((line) => (
                <li key={line.slotId}>
                  <span>{sessionTime(line.startsAt, line.endsAt, offer.venueTimeZone)}</span>
                  <strong>{money(line.amountPaise)}</strong>
                </li>
              ))}
            </ul>
            <p className="booking-total">
              <strong>Total</strong>
              <strong>{money(offer.amountPaise)}</strong>
            </p>
            {seconds === 0 && !failure && <Alert severity="info">This price quote expired.</Alert>}
            {failure && <Alert severity="error">{problem(failure)}</Alert>}
            <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1}>
              {((seconds !== 0 && !reserve.isError) || retryHold) && (
                <Button
                  variant="contained"
                  disabled={reserve.isPending}
                  onClick={() => reserve.mutate(offer.quoteId)}
                >
                  {reserve.isPending
                    ? 'Reserving…'
                    : retryHold
                      ? 'Retry reservation'
                      : 'Reserve sessions'}
                </Button>
              )}
              {!conflict && !retryHold && (seconds === 0 || quoteExpired) && !reserve.isPending && (
                <Button onClick={refreshQuote} variant="contained">
                  Get fresh pricing
                </Button>
              )}
              <Button component={Link} to={back}>
                Back to sessions
              </Button>
            </Stack>
          </>
        )}
        {quote.isError && (
          <Stack direction="row" spacing={1}>
            <Button onClick={() => void quote.refetch()}>Retry quote</Button>
            <Button component={Link} to={back}>
              Back to sessions
            </Button>
          </Stack>
        )}
      </Stack>
    </section>
  );
}

function BookingSummary({
  booking,
  announceStatus = false,
}: {
  booking: Booking;
  announceStatus?: boolean;
}) {
  return (
    <div className="booking-summary">
      <Chip label={labels[booking.status]} role={announceStatus ? 'status' : undefined} />
      <p>{sessionTime(booking.startsAt, booking.endsAt, booking.venueTimeZone)}</p>
      <p>
        {booking.slotIds.length} {booking.slotIds.length === 1 ? 'session' : 'sessions'} ·{' '}
        {money(booking.totalPaise)}
      </p>
    </div>
  );
}

export function BookingDetailsPage() {
  const bookingId = useParams().bookingId;
  const { profile } = useSession();
  const client = useQueryClient();
  const [confirmCancel, setConfirmCancel] = useState(false);
  const keepBooking = useRef<HTMLButtonElement>(null);
  const detailKey = ['booking', profile?.accountId, bookingId];
  const details = useQuery({
    queryKey: detailKey,
    queryFn: ({ signal }) => bookingApi.detail(bookingId!, signal),
    enabled: isId(bookingId),
    refetchInterval: (query) => (query.state.data?.status === 'PENDING_PAYMENT' ? 10000 : false),
  });
  const cancel = useMutation({
    mutationFn: bookingApi.cancel,
    onSuccess: async (updated) => {
      await client.cancelQueries({ queryKey: detailKey, exact: true });
      client.setQueryData(detailKey, updated);
      setConfirmCancel(false);
      await Promise.all([
        client.invalidateQueries({ queryKey: ['booking-history', profile?.accountId] }),
        client.invalidateQueries({ queryKey: ['availability'] }),
      ]);
    },
  });
  const booking = details.data;
  const seconds = useSecondsLeft(
    booking?.status === 'PENDING_PAYMENT' ? booking.holdExpiresAt : null,
  );
  return (
    <section className="section-page" aria-labelledby="booking-title">
      <h1 id="booking-title">Booking status</h1>
      {!isId(bookingId) && <Alert severity="error">This booking is unavailable.</Alert>}
      {isId(bookingId) && details.isPending && <p role="status">Loading booking…</p>}
      {details.isError && (
        <Alert
          severity="error"
          action={<Button onClick={() => void details.refetch()}>Retry</Button>}
        >
          {problem(details.error)}
        </Alert>
      )}
      {booking && (
        <>
          <BookingSummary booking={booking} announceStatus />
          {seconds !== null &&
            (seconds > 0 ? (
              <Alert severity="info" role="status">
                Sessions held for{' '}
                <span role="timer" aria-live="off">
                  {Math.floor(seconds / 60)}:{String(seconds % 60).padStart(2, '0')}
                </span>
                .
              </Alert>
            ) : (
              <Alert severity="warning">
                The hold deadline passed. Refresh to check the latest booking status.
              </Alert>
            ))}
          {profile && booking.holdExpiresAt && (
            <PaymentCheckout
              key={profile.accountId + booking.bookingId}
              actorId={profile.accountId}
              booking={booking}
              canPay={seconds !== null && seconds > 0}
              onStatusChange={() => void details.refetch()}
            />
          )}
          <Button onClick={() => void details.refetch()} disabled={details.isFetching}>
            Refresh status
          </Button>
          {(booking.status === 'CONFIRMED' || (seconds !== null && seconds > 0)) && (
            <Button color="error" onClick={() => setConfirmCancel(true)}>
              Cancel booking
            </Button>
          )}
          <Dialog
            open={confirmCancel}
            onClose={() => !cancel.isPending && setConfirmCancel(false)}
            aria-labelledby="cancel-booking-title"
            slotProps={{ transition: { onEntered: () => keepBooking.current?.focus() } }}
          >
            <DialogTitle id="cancel-booking-title">Cancel this booking?</DialogTitle>
            <DialogContent>
              Eligible cancellations release your reserved sessions. The booking policy determines
              any refund.
              {cancel.isError && <Alert severity="error">{problem(cancel.error)}</Alert>}
            </DialogContent>
            <DialogActions>
              <Button
                ref={keepBooking}
                disabled={cancel.isPending}
                onClick={() => {
                  cancel.reset();
                  setConfirmCancel(false);
                }}
              >
                Keep booking
              </Button>
              <Button
                color="error"
                disabled={cancel.isPending}
                onClick={() => cancel.mutate(booking.bookingId)}
              >
                {cancel.isPending ? 'Cancelling…' : 'Confirm cancellation'}
              </Button>
            </DialogActions>
          </Dialog>
        </>
      )}
      <Button component={Link} to="/bookings">
        Booking history
      </Button>
    </section>
  );
}

export function BookingHistoryPage() {
  const { profile } = useSession();
  const history = useInfiniteQuery({
    queryKey: ['booking-history', profile?.accountId],
    initialPageParam: undefined as string | undefined,
    queryFn: ({ pageParam, signal }) => bookingApi.history(pageParam, signal),
    getNextPageParam: (page) => page.nextCursor ?? undefined,
  });
  const bookings = history.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <section className="section-page" aria-labelledby="history-title">
      <h1 id="history-title">Booking history</h1>
      {history.isPending && <p role="status">Loading bookings…</p>}
      {history.isError && (
        <Alert
          severity="error"
          action={
            <Button
              onClick={() =>
                void (history.isFetchNextPageError ? history.fetchNextPage() : history.refetch())
              }
            >
              Retry
            </Button>
          }
        >
          {problem(history.error)}
        </Alert>
      )}
      {history.isSuccess && bookings.length === 0 && <p role="status">You have no bookings yet.</p>}
      <ul className="booking-lines booking-history">
        {bookings.map((booking) => (
          <li key={booking.bookingId}>
            <BookingSummary booking={booking} />
            <Button component={Link} to={`/bookings/${booking.bookingId}`}>
              View booking
            </Button>
          </li>
        ))}
      </ul>
      {history.hasNextPage && (
        <Button
          variant="outlined"
          disabled={history.isFetchingNextPage}
          onClick={() => void history.fetchNextPage()}
        >
          {history.isFetchingNextPage ? 'Loading…' : 'Load more bookings'}
        </Button>
      )}
    </section>
  );
}

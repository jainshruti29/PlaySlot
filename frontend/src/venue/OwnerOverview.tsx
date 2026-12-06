import { useQuery } from '@tanstack/react-query';
import {
  Alert,
  Button,
  Paper,
  Stack,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TableRow,
  Typography,
} from '@mui/material';
import { ApiError } from '../api/client';
import { venueApi } from './venueApi';

const rupeeInteger = new Intl.NumberFormat('en-IN');

function inr(paise: string) {
  const amount = BigInt(paise);
  return `₹${rupeeInteger.format(amount / 100n)}.${String(amount % 100n).padStart(2, '0')}`;
}

function occupancy(booked: number, capacity: number) {
  return capacity
    ? `${Math.round((booked / capacity) * 100)}% (${booked}/${capacity} slots)`
    : 'No generated capacity';
}

export default function OwnerOverview({ venueId, actor }: { venueId: string; actor: string }) {
  const dashboard = useQuery({
    queryKey: ['owner-dashboard', actor, venueId],
    gcTime: 0,
    retry: false,
    queryFn: ({ signal }) => venueApi.dashboard(venueId, signal),
  });
  if (dashboard.isPending) return <p role="status">Loading venue overview…</p>;
  if (dashboard.isError) {
    const denied =
      dashboard.error instanceof ApiError && [403, 404].includes(dashboard.error.status ?? 0);
    return (
      <Alert
        severity="error"
        action={
          denied ? undefined : <Button onClick={() => void dashboard.refetch()}>Retry</Button>
        }
      >
        {denied
          ? 'The overview is available to venue owners.'
          : 'Unable to load the venue overview.'}
      </Alert>
    );
  }
  const data = dashboard.data;
  const dates = new Intl.DateTimeFormat('en-IN', { dateStyle: 'medium', timeZone: 'UTC' });
  const times = new Intl.DateTimeFormat('en-IN', {
    dateStyle: 'medium',
    timeStyle: 'short',
    timeZone: data.timeZone,
  });
  const finalDay = new Date(`${data.untilDateExclusive}T00:00:00Z`);
  finalDay.setUTCDate(finalDay.getUTCDate() - 1);

  return (
    <section className="venue-stack" aria-labelledby="owner-overview-title">
      <div className="venue-toolbar">
        <div>
          <h2 id="owner-overview-title">Venue overview</h2>
          <p>
            {dates.format(new Date(`${data.fromDate}T00:00:00Z`))} – {dates.format(finalDay)} ·{' '}
            {data.timeZone}
          </p>
        </div>
        <Button disabled={dashboard.isFetching} onClick={() => void dashboard.refetch()}>
          Refresh overview
        </Button>
      </div>
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
        <Paper variant="outlined" sx={{ p: 2, flex: 1 }}>
          <Typography component="h3">Occupancy</Typography>
          <Typography variant="h5">{occupancy(data.bookedSlots, data.bookableSlots)}</Typography>
        </Paper>
        <Paper variant="outlined" sx={{ p: 2, flex: 1 }}>
          <Typography component="h3">Gross booking value</Typography>
          <Typography variant="h5">{inr(data.grossBookingValuePaise)}</Typography>
          <Typography variant="body2">
            Confirmed and completed bookings before refunds and fees.
          </Typography>
        </Paper>
      </Stack>
      <section className="venue-panel" aria-labelledby="court-activity-title">
        <h3 id="court-activity-title">Court activity</h3>
        {data.courts.length === 0 ? (
          <p>No courts configured.</p>
        ) : (
          <TableContainer>
            <Table size="small" aria-labelledby="court-activity-title">
              <TableHead>
                <TableRow>
                  <TableCell>Court</TableCell>
                  <TableCell align="right">Reservations</TableCell>
                  <TableCell align="right">Occupancy</TableCell>
                  <TableCell align="right">Gross value</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {data.courts.map((court) => (
                  <TableRow key={court.courtId}>
                    <TableCell component="th" scope="row">
                      {court.name}
                    </TableCell>
                    <TableCell align="right">{court.reservations}</TableCell>
                    <TableCell align="right">
                      {occupancy(court.bookedSlots, court.bookableSlots)}
                    </TableCell>
                    <TableCell align="right">{inr(court.grossBookingValuePaise)}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </TableContainer>
        )}
      </section>
      <section className="venue-panel" aria-labelledby="upcoming-bookings-title">
        <h3 id="upcoming-bookings-title">Upcoming reservations</h3>
        {data.upcoming.length === 0 ? (
          <p>No upcoming reservations this week.</p>
        ) : (
          <>
            <ul>
              {data.upcoming.map((booking) => (
                <li key={booking.bookingId}>
                  {times.formatRange(new Date(booking.startsAt), new Date(booking.endsAt))} ·{' '}
                  {booking.courtName} · {booking.channel === 'WALK_IN' ? 'Walk-in' : 'Online'}
                </li>
              ))}
            </ul>
            {data.upcoming.length === 20 && <p>Showing the next 20 reservations.</p>}
          </>
        )}
      </section>
    </section>
  );
}

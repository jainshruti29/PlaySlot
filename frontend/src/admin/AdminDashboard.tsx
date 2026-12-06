import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import {
  Alert,
  Box,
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
import { useSession } from '../auth/session';
import VenueReviewPanel from './VenueReviewPanel';
import { adminDashboardApi, type AdminSection, type AdminSummary } from './adminDashboardApi';

const number = new Intl.NumberFormat('en-IN');
const timestamp = new Intl.DateTimeFormat('en-IN', {
  dateStyle: 'medium',
  timeStyle: 'short',
});
const sections = [
  { id: 'venues', title: 'Venues', headers: ['Venue', 'Approval', 'Publication'] },
  { id: 'bookings', title: 'Bookings', headers: ['Court', 'Booking status', 'Venue'] },
  {
    id: 'payment-exceptions',
    title: 'Payment exceptions',
    headers: ['Source', 'Finding', 'Subject'],
  },
] as const;

function formatCode(value: string) {
  return value.toLowerCase().replaceAll('_', ' ');
}

function isDenied(error: unknown) {
  return error instanceof ApiError && (error.status === 401 || error.status === 403);
}

function SummaryCards({ summary }: { summary: AdminSummary }) {
  const cards = [
    {
      label: 'Users',
      value: summary.users,
      details: [`${number.format(summary.activeUsers)} active`],
    },
    {
      label: 'Venues',
      value: summary.venues,
      details: [
        `${number.format(summary.publishedVenues)} published`,
        `${number.format(summary.venuesInReview)} in review`,
      ],
    },
    {
      label: 'Bookings',
      value: summary.bookings,
      details: [
        `${number.format(summary.confirmedBookings)} confirmed`,
        `${number.format(summary.pendingBookings)} pending payment`,
      ],
    },
    {
      label: 'Open payment findings',
      value: summary.openPaymentFindings,
      details: [`${number.format(summary.captureReviewCases)} capture review records`],
    },
  ];
  return (
    <>
      <Box
        sx={{
          display: 'grid',
          gap: 2,
          gridTemplateColumns: { xs: '1fr', sm: 'repeat(2, 1fr)', lg: 'repeat(4, 1fr)' },
        }}
      >
        {cards.map((card) => (
          <Paper variant="outlined" sx={{ p: 2 }} key={card.label}>
            <Typography component="h2">{card.label}</Typography>
            <Typography variant="h4" component="p">
              {number.format(card.value)}
            </Typography>
            {card.details.map((detail) => (
              <Typography variant="body2" key={detail}>
                {detail}
              </Typography>
            ))}
          </Paper>
        ))}
      </Box>
      <Paper
        component="section"
        variant="outlined"
        sx={{ p: 2 }}
        aria-labelledby="admin-operations"
      >
        <Typography id="admin-operations" component="h2" variant="h6">
          Operational backlog
        </Typography>
        <dl>
          <dt>Expired holds awaiting release</dt>
          <dd>{number.format(summary.expiredHoldsAwaitingRelease)}</dd>
          <dt>Capture events awaiting verification</dt>
          <dd>{number.format(summary.pendingCaptureEvents)}</dd>
          <dt>Unresolved refunds</dt>
          <dd>{number.format(summary.unresolvedRefunds)}</dd>
        </dl>
      </Paper>
    </>
  );
}

function Dashboard({ actor }: { actor: string }) {
  const [reviewVenueId, setReviewVenueId] = useState<string>();
  const [selection, setSelection] = useState<{ section: AdminSection; page: number }>({
    section: 'venues',
    page: 0,
  });
  const { section, page } = selection;
  const summary = useQuery({
    queryKey: ['admin-dashboard', actor, 'summary'],
    gcTime: 0,
    retry: false,
    queryFn: ({ signal }) => adminDashboardApi.summary(signal),
  });
  const records = useQuery({
    queryKey: ['admin-dashboard', actor, section, page],
    gcTime: 0,
    retry: false,
    enabled: summary.isSuccess,
    queryFn: ({ signal }) => adminDashboardApi.page(section, page, signal),
  });
  const current = sections.find((item) => item.id === section)!;
  if (isDenied(summary.error) || isDenied(records.error)) {
    return <Alert severity="error">Administrator access is required.</Alert>;
  }
  return (
    <Stack spacing={3}>
      <Stack direction="row" justifyContent="space-between" alignItems="center">
        <Typography component="h1" variant="h4">
          Administrator dashboard
        </Typography>
        <Button
          disabled={summary.isFetching}
          onClick={() => {
            void summary.refetch();
            if (summary.isSuccess) void records.refetch();
          }}
        >
          Refresh
        </Button>
      </Stack>
      {summary.isPending && <p role="status">Loading dashboard metrics…</p>}
      {summary.isError && <Alert severity="error">Unable to load dashboard metrics.</Alert>}
      {summary.data && (
        <>
          <Typography variant="body2">
            Snapshot {timestamp.format(new Date(summary.data.asOf))}
          </Typography>
          <SummaryCards summary={summary.data} />
          <Stack
            component="nav"
            direction="row"
            flexWrap="wrap"
            gap={1}
            aria-label="Dashboard records"
          >
            {sections.map((item) => (
              <Button
                key={item.id}
                aria-pressed={section === item.id}
                variant={section === item.id ? 'contained' : 'text'}
                onClick={() => {
                  setReviewVenueId(undefined);
                  setSelection({ section: item.id, page: 0 });
                }}
              >
                {item.title}
              </Button>
            ))}
          </Stack>
          {section === 'venues' && reviewVenueId && (
            <VenueReviewPanel
              key={reviewVenueId}
              actor={actor}
              venueId={reviewVenueId}
              close={() => setReviewVenueId(undefined)}
            />
          )}
          <Paper
            component="section"
            variant="outlined"
            sx={{ p: 2 }}
            aria-labelledby="admin-records"
          >
            <Typography id="admin-records" component="h2" variant="h6">
              {current.title}
            </Typography>
            {records.isPending && <p role="status">Loading records…</p>}
            {records.isError && (
              <Alert
                severity="error"
                action={<Button onClick={() => void records.refetch()}>Retry</Button>}
              >
                Unable to load records.
              </Alert>
            )}
            {records.data && (
              <>
                {records.data.items.length === 0 ? (
                  <p>No records on this page.</p>
                ) : (
                  <TableContainer>
                    <Table size="small" aria-labelledby="admin-records">
                      <TableHead>
                        <TableRow>
                          {current.headers.map((heading) => (
                            <TableCell key={heading}>{heading}</TableCell>
                          ))}
                          <TableCell>Recorded at</TableCell>
                          {section === 'venues' && <TableCell>Review</TableCell>}
                          {section === 'bookings' && (
                            <TableCell align="right">Value (INR paise)</TableCell>
                          )}
                        </TableRow>
                      </TableHead>
                      <TableBody>
                        {records.data.items.map((entry, index) => (
                          <TableRow key={`${page}:${index}`}>
                            <TableCell component="th" scope="row">
                              {section === 'payment-exceptions'
                                ? formatCode(entry.label)
                                : entry.label}
                            </TableCell>
                            <TableCell>{formatCode(entry.status)}</TableCell>
                            <TableCell>
                              {section === 'bookings' ? entry.context : formatCode(entry.context)}
                            </TableCell>
                            <TableCell>{timestamp.format(new Date(entry.occurredAt))}</TableCell>
                            {section === 'venues' && (
                              <TableCell>
                                {entry.recordId && (
                                  <Button
                                    aria-label={`Review ${entry.label}`}
                                    onClick={() => setReviewVenueId(entry.recordId ?? undefined)}
                                  >
                                    Review
                                  </Button>
                                )}
                              </TableCell>
                            )}
                            {section === 'bookings' && (
                              <TableCell align="right">
                                {number.format(entry.amountPaise ?? 0)}
                              </TableCell>
                            )}
                          </TableRow>
                        ))}
                      </TableBody>
                    </Table>
                  </TableContainer>
                )}
                <Stack direction="row" spacing={1} alignItems="center">
                  <Button
                    disabled={page === 0}
                    onClick={() => setSelection({ section, page: page - 1 })}
                  >
                    Previous
                  </Button>
                  <Typography component="span">Page {page + 1}</Typography>
                  <Button
                    disabled={!records.data.hasNext}
                    onClick={() => setSelection({ section, page: page + 1 })}
                  >
                    Next
                  </Button>
                </Stack>
              </>
            )}
          </Paper>
        </>
      )}
    </Stack>
  );
}

export default function AdminDashboard() {
  const { profile } = useSession();
  return profile?.platformRoles.includes('ADMIN') ? (
    <Dashboard key={profile.accountId} actor={profile.accountId} />
  ) : (
    <Alert severity="error">Administrator access is required.</Alert>
  );
}

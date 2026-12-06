import { useState } from 'react';
import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, Button, MenuItem, Paper, Stack, TextField, Typography } from '@mui/material';
import { ApiError } from '../api/client';
import { venueApi } from '../venue/venueApi';

type Action = 'APPROVE' | 'REJECT' | 'SUSPEND';

const labels: Record<Action, string> = { APPROVE: 'Approve', REJECT: 'Reject', SUSPEND: 'Suspend' };
const codePattern = '[A-Z][A-Z0-9_]{0,63}';
const timestamp = new Intl.DateTimeFormat('en-IN', { dateStyle: 'medium', timeStyle: 'short' });

export default function VenueReviewPanel({
  actor,
  venueId,
  close,
}: {
  actor: string;
  venueId: string;
  close: () => void;
}) {
  const client = useQueryClient();
  const [action, setAction] = useState<Action>('APPROVE');
  const [reason, setReason] = useState('');
  const detailKey = ['admin-venue-review', actor, venueId];
  const historyKey = ['admin-venue-review-history', actor, venueId];
  const venue = useQuery({
    queryKey: detailKey,
    gcTime: 0,
    retry: false,
    queryFn: ({ signal }) => venueApi.adminVenue(venueId, signal),
  });
  const history = useInfiniteQuery({
    queryKey: historyKey,
    gcTime: 0,
    retry: false,
    enabled: venue.isSuccess,
    initialPageParam: undefined as number | undefined,
    queryFn: ({ pageParam, signal }) => venueApi.reviewHistory(venueId, pageParam, signal),
    getNextPageParam: (last) => last.nextBefore ?? undefined,
  });
  const decision = useMutation({
    mutationFn: (input: { action: Action; reasonCode: string; expectedVersion: number }) =>
      venueApi.venueDecision(venueId, input),
    onSuccess: async (updated) => {
      client.setQueryData(detailKey, updated);
      setReason('');
      await Promise.all([
        client.invalidateQueries({ queryKey: historyKey }),
        client.invalidateQueries({ queryKey: ['admin-dashboard', actor] }),
      ]);
    },
  });
  const actions: Action[] =
    venue.data?.approvalState === 'IN_REVIEW'
      ? ['APPROVE', 'REJECT']
      : venue.data?.approvalState === 'APPROVED'
        ? ['SUSPEND']
        : [];
  const selected = actions.includes(action) ? action : actions[0];
  return (
    <Paper
      component="section"
      variant="outlined"
      sx={{ p: 2 }}
      aria-labelledby="venue-review-title"
    >
      <Stack spacing={2}>
        <Stack direction="row" justifyContent="space-between">
          <Typography component="h2" id="venue-review-title" variant="h6">
            Venue review
          </Typography>
          <Button onClick={close}>Close review</Button>
        </Stack>
        {venue.isPending && <p role="status">Loading venue review…</p>}
        {venue.isError && <Alert severity="error">You could not open this venue review.</Alert>}
        {venue.data && (
          <>
            <Typography component="h3" variant="h6">
              {venue.data.name}
            </Typography>
            <Typography>
              {venue.data.address.line1}, {venue.data.address.locality}, {venue.data.address.region}
            </Typography>
            <Typography>
              Approval status: {venue.data.approvalState.toLowerCase().replaceAll('_', ' ')}
            </Typography>
            {decision.isSuccess && <Alert severity="success">Decision recorded.</Alert>}
            {decision.isError && (
              <Alert
                severity="error"
                action={
                  <Button
                    onClick={() => {
                      decision.reset();
                      void venue.refetch();
                    }}
                  >
                    Reload review
                  </Button>
                }
              >
                {decision.error instanceof ApiError && decision.error.status === 409
                  ? 'This venue changed. Reload the review before deciding.'
                  : 'Unable to record the decision.'}
              </Alert>
            )}
            {selected && (
              <Stack
                component="form"
                spacing={2}
                onSubmit={(event) => {
                  event.preventDefault();
                  if (venue.data && new RegExp(`^${codePattern}$`).test(reason)) {
                    decision.mutate({
                      action: selected,
                      expectedVersion: venue.data.version,
                      reasonCode: reason,
                    });
                  }
                }}
              >
                <TextField
                  select
                  label="Decision"
                  value={selected}
                  disabled={decision.isPending}
                  onChange={(event) => setAction(event.target.value as Action)}
                >
                  {actions.map((item) => (
                    <MenuItem key={item} value={item}>
                      {labels[item]}
                    </MenuItem>
                  ))}
                </TextField>
                <TextField
                  label="Reason code"
                  required
                  value={reason}
                  disabled={decision.isPending}
                  onChange={(event) => setReason(event.target.value.toUpperCase())}
                  helperText="Use uppercase letters, digits and underscores."
                  slotProps={{ htmlInput: { pattern: codePattern, maxLength: 64 } }}
                />
                <Button type="submit" variant="contained" disabled={!reason || decision.isPending}>
                  {labels[selected]} venue
                </Button>
              </Stack>
            )}
            <Typography component="h3" variant="h6">
              Review history
            </Typography>
            {history.isPending && <p role="status">Loading review history…</p>}
            {history.isError && <Alert severity="error">Unable to load review history.</Alert>}
            {history.data?.pages[0].items.length === 0 && <p>No review decisions recorded.</p>}
            {history.data && (
              <ul>
                {history.data.pages
                  .flatMap((page) => page.items)
                  .map((entry) => (
                    <li key={entry.id}>
                      {timestamp.format(new Date(entry.recordedAt))} ·{' '}
                      {entry.action.toLowerCase().replaceAll('_', ' ')}
                      {entry.reasonCode && ` · ${entry.reasonCode}`} · Reviewer {entry.actorId}
                    </li>
                  ))}
              </ul>
            )}
            {history.hasNextPage && (
              <Button
                disabled={history.isFetchingNextPage}
                onClick={() => void history.fetchNextPage()}
              >
                Older decisions
              </Button>
            )}
          </>
        )}
      </Stack>
    </Paper>
  );
}

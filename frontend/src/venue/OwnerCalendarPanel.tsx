import { useRef, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Alert,
  Button,
  Chip,
  MenuItem,
  Stack,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TableRow,
  TextField,
} from '@mui/material';
import { ApiError } from '../api/client';
import { isoDateInZone } from './forms';
import { venueApi, type Venue } from './venueApi';

const states = {
  AVAILABLE: { label: 'Available', color: 'success' },
  HELD: { label: 'Held', color: 'warning' },
  BOOKED: { label: 'Booked', color: 'primary' },
  BLOCKED: { label: 'Blocked', color: 'default' },
} as const;

function shiftDate(date: string, days: number) {
  const value = new Date(`${date}T00:00:00Z`);
  value.setUTCDate(value.getUTCDate() + days);
  return value.toISOString().slice(0, 10);
}

export default function OwnerCalendarPanel({ venue, actor }: { venue: Venue; actor: string }) {
  const venueId = venue.venueId;
  const [date, setDate] = useState(() => isoDateInZone(venue.venueTimeZone));
  const [days, setDays] = useState(1);
  const [selection, setSelection] = useState<{
    courtId: string;
    startsAt: string;
    endsAt: string;
  }>();
  const [reason, setReason] = useState('');
  const blockButton = useRef<HTMLButtonElement>(null);
  const heading = useRef<HTMLHeadingElement>(null);
  const client = useQueryClient();
  const calendar = useQuery({
    queryKey: ['owner-calendar', actor, venueId, date, days],
    gcTime: 0,
    enabled: date !== '',
    retry: false,
    queryFn: ({ signal }) => venueApi.calendar(venueId, date, days, signal),
  });
  const changes = useMutation({
    mutationFn: async (
      change: { closureId: string } | { block: NonNullable<typeof selection>; reason: string },
    ) => {
      if ('closureId' in change) await venueApi.cancelClosure(venueId, change.closureId);
      else await venueApi.closure(venueId, { ...change.block, reason: change.reason });
    },
    onSuccess: async () => {
      setSelection(undefined);
      setReason('');
      heading.current?.focus();
      await Promise.all([
        client.invalidateQueries({ queryKey: ['owner-calendar', actor, venueId] }),
        client.invalidateQueries({ queryKey: ['owner-dashboard', actor, venueId] }),
      ]);
    },
  });
  const go = (next: string) => {
    setSelection(undefined);
    setReason('');
    changes.reset();
    setDate(next);
  };
  const range = new Intl.DateTimeFormat('en-IN', {
    dateStyle: 'medium',
    timeStyle: 'short',
    timeZone: calendar.data?.timeZone ?? venue.venueTimeZone,
  });
  const times = (start: string, end: string) => range.formatRange(new Date(start), new Date(end));
  return (
    <section className="venue-stack" aria-labelledby="owner-calendar-title">
      <h2 ref={heading} id="owner-calendar-title" tabIndex={-1}>
        Booking calendar
      </h2>
      <div className="venue-toolbar">
        <TextField
          type="date"
          label="Start date"
          value={date}
          onChange={(event) => go(event.target.value)}
          slotProps={{ inputLabel: { shrink: true } }}
          disabled={changes.isPending}
        />
        <TextField
          select
          label="Calendar view"
          value={days}
          disabled={changes.isPending}
          onChange={(event) => {
            go(date);
            setDays(Number(event.target.value));
          }}
        >
          <MenuItem value={1}>Daily</MenuItem>
          <MenuItem value={7}>Weekly</MenuItem>
        </TextField>
        <Button disabled={!date || changes.isPending} onClick={() => go(shiftDate(date, -days))}>
          Previous
        </Button>
        <Button disabled={!date || changes.isPending} onClick={() => go(shiftDate(date, days))}>
          Next
        </Button>
        <Button disabled={!date || calendar.isFetching} onClick={() => void calendar.refetch()}>
          Refresh
        </Button>
      </div>
      {!date && <p>Select a start date.</p>}
      {date && calendar.isPending && <p role="status">Loading calendar…</p>}
      {calendar.isError && <Alert severity="error">Unable to load this venue’s calendar.</Alert>}
      {changes.isError && (
        <Alert severity="error">
          {changes.error instanceof ApiError && changes.error.status === 409
            ? 'This session has changed or overlaps a reservation. Refresh the calendar and try again.'
            : 'Unable to update the block.'}
        </Alert>
      )}
      {changes.isSuccess && <p role="status">Calendar updated.</p>}
      {selection && (
        <Stack
          component="form"
          spacing={2}
          onSubmit={(event) => {
            event.preventDefault();
            if (reason.trim()) changes.mutate({ block: selection, reason: reason.trim() });
          }}
        >
          <h3>Block session</h3>
          <p>{times(selection.startsAt, selection.endsAt)}</p>
          <TextField
            label="Reason"
            autoFocus
            value={reason}
            onChange={(event) => setReason(event.target.value)}
            required
            slotProps={{ htmlInput: { maxLength: 160 } }}
          />
          <Stack direction="row" spacing={1}>
            <Button
              type="submit"
              variant="contained"
              disabled={changes.isPending || !reason.trim()}
            >
              Confirm block
            </Button>
            <Button
              type="button"
              disabled={changes.isPending}
              onClick={() => {
                setSelection(undefined);
                blockButton.current?.focus();
              }}
            >
              Cancel
            </Button>
          </Stack>
        </Stack>
      )}
      {calendar.data?.courts.length === 0 && <p>No courts configured.</p>}
      {calendar.data?.courts.map((court) => (
        <section
          key={court.courtId}
          className="venue-panel"
          aria-labelledby={`calendar-${court.courtId}`}
        >
          <h3 id={`calendar-${court.courtId}`}>{court.name}</h3>
          {court.sessions.length === 0 ? (
            <p>No generated sessions in this period.</p>
          ) : (
            <TableContainer>
              <Table size="small" aria-labelledby={`calendar-${court.courtId}`}>
                <TableHead>
                  <TableRow>
                    <TableCell>Session</TableCell>
                    <TableCell>Status</TableCell>
                    <TableCell>Action</TableCell>
                  </TableRow>
                </TableHead>
                <TableBody>
                  {court.sessions.map((slot) => (
                    <TableRow key={slot.slotId}>
                      <TableCell>{times(slot.startsAt, slot.endsAt)}</TableCell>
                      <TableCell>
                        <Chip size="small" {...states[slot.status]} />
                      </TableCell>
                      <TableCell>
                        {slot.canBlock && (
                          <Button
                            disabled={changes.isPending}
                            aria-label={`Block ${court.name}, ${times(slot.startsAt, slot.endsAt)}`}
                            onClick={(event) => {
                              blockButton.current = event.currentTarget;
                              changes.reset();
                              setReason('');
                              setSelection({
                                courtId: court.courtId,
                                startsAt: slot.startsAt,
                                endsAt: slot.endsAt,
                              });
                            }}
                          >
                            Block
                          </Button>
                        )}
                      </TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            </TableContainer>
          )}
        </section>
      ))}
      {!!calendar.data?.blocks.length && (
        <section className="venue-panel">
          <h3>Scheduled blocks</h3>
          <ul>
            {calendar.data.blocks.map((block) => (
              <li key={block.id}>
                {times(block.startsAt, block.endsAt)} ·{' '}
                {calendar.data?.courts.find((court) => court.courtId === block.courtId)?.name ??
                  'All courts'}{' '}
                · {block.reason}
                {block.courtId && new Date(block.endsAt).getTime() > calendar.dataUpdatedAt && (
                  <Button
                    disabled={changes.isPending}
                    onClick={() => {
                      setSelection(undefined);
                      changes.mutate({ closureId: block.id });
                    }}
                  >
                    Remove block
                  </Button>
                )}
              </li>
            ))}
          </ul>
        </section>
      )}
    </section>
  );
}

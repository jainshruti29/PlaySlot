import { useState } from 'react';
import { Alert, Button } from '@mui/material';
import { useQuery } from '@tanstack/react-query';
import { fetchSports, fetchVenueAvailability } from './discoveryApi';
import type { AvailableSlot } from './discoveryApi';

const rupees = new Intl.NumberFormat('en-IN', {
  style: 'currency',
  currency: 'INR',
  maximumFractionDigits: 0,
});

function price(paise: number) {
  const value = BigInt(paise);
  return `${rupees.format(value / 100n)}.${String(value % 100n).padStart(2, '0')}`;
}

function localDate(zone: string) {
  const parts = new Intl.DateTimeFormat('en-CA', {
    timeZone: zone,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
  }).formatToParts(new Date());
  return ['year', 'month', 'day']
    .map((type) => parts.find((part) => part.type === type)?.value)
    .join('-');
}

interface Court {
  courtId: string;
  name: string;
  sports: string[];
}

interface Selection {
  courtId: string;
  slots: AvailableSlot[];
}

function contiguous(slots: AvailableSlot[]) {
  return slots.every(
    (slot, index) =>
      index === 0 || Date.parse(slots[index - 1].endsAt) === Date.parse(slot.startsAt),
  );
}

export default function SlotSelection({
  venueId,
  zone,
  courts,
}: {
  venueId: string;
  zone: string;
  courts: Court[];
}) {
  const [today] = useState(() => localDate(zone));
  const [date, setDate] = useState(today);
  const [sport, setSport] = useState('');
  const [selection, setSelection] = useState<Selection>();
  const [message, setMessage] = useState('');
  const [checking, setChecking] = useState(false);
  const [verified, setVerified] = useState(false);
  const clock = new Intl.DateTimeFormat('en-IN', {
    timeZone: zone,
    hour: 'numeric',
    minute: '2-digit',
    timeZoneName: 'shortOffset',
  });
  const sports = useQuery({
    queryKey: ['discovery', 'sports'],
    queryFn: ({ signal }) => fetchSports(signal),
    enabled: courts.length > 0,
  });
  const availableSports =
    sports.data?.filter(({ name }) => courts.some((court) => court.sports.includes(name))) ?? [];
  const sportId = sport || (availableSports.length === 1 ? availableSports[0].id : '');
  const availability = useQuery({
    queryKey: ['availability', venueId, date, sportId],
    queryFn: ({ signal }) => fetchVenueAvailability(venueId, date, sportId, signal),
    enabled: Boolean(date && date >= today && sportId),
    gcTime: 0,
  });

  function reset() {
    setSelection(undefined);
    setVerified(false);
    setMessage('');
  }

  function toggle(courtId: string, slot: AvailableSlot) {
    if (!slot.available || slot.pricePaise === null) return;
    setVerified(false);
    setMessage('');
    if (selection && selection.courtId !== courtId) {
      setMessage('Clear your selection before choosing another court.');
      return;
    }
    const previous = selection?.slots ?? [];
    const next = previous.some(({ slotId }) => slotId === slot.slotId)
      ? previous.filter(({ slotId }) => slotId !== slot.slotId)
      : [...previous, slot].sort((a, b) => Date.parse(a.startsAt) - Date.parse(b.startsAt));
    if (!contiguous(next)) {
      setMessage('Choose consecutive sessions on one court.');
      return;
    }
    if (!Number.isSafeInteger(next.reduce((sum, entry) => sum + (entry.pricePaise ?? 0), 0))) {
      setMessage('This selection exceeds the supported total. Select fewer sessions.');
      return;
    }
    setSelection(next.length ? { courtId, slots: next } : undefined);
  }

  async function checkSelection() {
    if (!selection || checking) return;
    setChecking(true);
    setMessage('');
    try {
      const { data } = await availability.refetch({ throwOnError: true });
      const latest = data?.find(({ courtId }) => courtId === selection.courtId)?.slots ?? [];
      const matched = selection.slots.flatMap((chosen) => {
        const fresh = latest.find(
          (slot) =>
            slot.slotId === chosen.slotId &&
            slot.startsAt === chosen.startsAt &&
            slot.endsAt === chosen.endsAt &&
            slot.available &&
            slot.pricePaise !== null,
        );
        return fresh ? [fresh] : [];
      });
      if (matched.length !== selection.slots.length || !contiguous(matched)) {
        reset();
        setMessage('Some selected sessions are no longer available. Choose your sessions again.');
        return;
      }
      const total = matched.reduce((sum, slot) => sum + (slot.pricePaise ?? 0), 0);
      if (!Number.isSafeInteger(total)) {
        reset();
        setMessage('The refreshed total exceeds the supported range. Select fewer sessions.');
        return;
      }
      if (matched.some((slot, index) => slot.pricePaise !== selection.slots[index].pricePaise)) {
        setSelection({ ...selection, slots: matched });
        setVerified(false);
        setMessage('The price changed. Review the new total and continue again.');
        return;
      }
      setVerified(true);
      setMessage(
        'Availability checked. Checkout is not available yet. No sessions have been reserved.',
      );
    } catch {
      setVerified(false);
      setMessage('Could not refresh availability. Try again before continuing.');
    } finally {
      setChecking(false);
    }
  }

  if (!courts.length) return null;
  const blocks = availability.data ?? [];
  const total = selection?.slots.reduce((sum, slot) => sum + (slot.pricePaise ?? 0), 0) ?? 0;
  const minutes = selection?.slots.reduce((sum, slot) => sum + slot.durationMinutes, 0) ?? 0;
  return (
    <section className="slot-picker" aria-labelledby="slot-picker-title">
      <h2 id="slot-picker-title">Choose your sessions</h2>
      <div className="slot-controls">
        <div className="discovery-field">
          <label htmlFor="slot-date">Date</label>
          <input
            id="slot-date"
            type="date"
            min={today}
            value={date}
            disabled={checking}
            onChange={(event) => {
              setDate(event.target.value);
              reset();
            }}
          />
        </div>
        <div className="discovery-field">
          <label htmlFor="slot-sport">Sport</label>
          <select
            id="slot-sport"
            value={sportId}
            disabled={checking || sports.isPending}
            onChange={(event) => {
              setSport(event.target.value);
              reset();
            }}
          >
            <option value="">Choose a sport</option>
            {availableSports.map(({ id, name }) => (
              <option key={id} value={id}>
                {name}
              </option>
            ))}
          </select>
        </div>
      </div>
      <p className="slot-zone">Times shown in {zone.replaceAll('_', ' ')}.</p>
      {sports.isError && (
        <Alert
          severity="error"
          action={<Button onClick={() => void sports.refetch()}>Retry</Button>}
        >
          Sport options are unavailable.
        </Alert>
      )}
      {!sportId && sports.isSuccess && (
        <p>
          {availableSports.length
            ? 'Choose a sport to view sessions.'
            : 'No sports are available for these courts.'}
        </p>
      )}
      {date && date < today && <p role="status">Choose today or a future date.</p>}
      {availability.isFetching && <p role="status">Refreshing sessions…</p>}
      {availability.isError && (
        <Alert
          severity="error"
          action={<Button onClick={() => void availability.refetch()}>Retry</Button>}
        >
          Sessions could not be loaded.
        </Alert>
      )}
      {availability.isSuccess && blocks.every(({ slots }) => slots.length === 0) && (
        <p role="status">No available sessions on this date.</p>
      )}
      {blocks.map(({ courtId, slots }) => (
        <div className="slot-court" key={courtId}>
          <h3>{courts.find((court) => court.courtId === courtId)?.name ?? 'Court'}</h3>
          {slots.length ? (
            <ul className="slot-grid">
              {slots.map((slot) => {
                const pressed =
                  selection?.slots.some(({ slotId }) => slotId === slot.slotId) ?? false;
                const selectable = slot.available && slot.pricePaise !== null;
                return (
                  <li key={slot.slotId}>
                    <Button
                      type="button"
                      variant={pressed ? 'contained' : 'outlined'}
                      aria-pressed={pressed}
                      disabled={!selectable || checking}
                      onClick={() => toggle(courtId, slot)}
                    >
                      <span>
                        {clock.formatRange(new Date(slot.startsAt), new Date(slot.endsAt))}
                      </span>
                      <small>
                        {selectable && slot.pricePaise !== null
                          ? price(slot.pricePaise)
                          : slot.pricePaise === null
                            ? 'Price unavailable'
                            : 'Unavailable'}
                      </small>
                    </Button>
                  </li>
                );
              })}
            </ul>
          ) : (
            <p>No available sessions for this court.</p>
          )}
        </div>
      ))}
      {selection && (
        <div className="slot-summary">
          <div>
            <h3>Your selection</h3>
            <p>
              {courts.find(({ courtId }) => courtId === selection.courtId)?.name} ·{' '}
              {selection.slots.length} {selection.slots.length === 1 ? 'session' : 'sessions'} ·{' '}
              {minutes} min
            </p>
            <strong>{price(total)} indicative total</strong>
          </div>
          <div className="discovery-card-actions">
            <Button onClick={reset} disabled={checking}>
              Clear selection
            </Button>
            <Button
              variant="contained"
              onClick={() => void checkSelection()}
              disabled={checking || verified}
            >
              {checking ? 'Checking availability…' : 'Continue to checkout'}
            </Button>
          </div>
        </div>
      )}
      <p role="status" className="discovery-message">
        {message}
      </p>
    </section>
  );
}

import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Alert, Button, Checkbox, FormControlLabel, MenuItem, TextField } from '@mui/material';
import { isoDateInZone, minute, text, validateWindows } from './forms';
import { Form } from './VenueEditors';
import { venueApi } from './venueApi';
import type { Court, Venue } from './venueApi';

const days = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday'];
function display(minuteOfDay: number) {
  return [Math.floor(minuteOfDay / 60), minuteOfDay % 60]
    .map((part) => String(part).padStart(2, '0'))
    .join(':');
}

function Windows({
  weekly,
  rows,
  remove,
}: {
  weekly: boolean;
  rows: string[];
  remove: (id: string) => void;
}) {
  return (
    <div className="venue-windows">
      {rows.map((id, index) => (
        <fieldset className="venue-window" key={id}>
          <legend>Window {index + 1}</legend>
          {weekly && (
            <TextField select name={'day-' + id} label="Day" defaultValue={String((index % 7) + 1)}>
              {days.map((day, dayIndex) => (
                <MenuItem key={day} value={String(dayIndex + 1)}>
                  {day}
                </MenuItem>
              ))}
            </TextField>
          )}
          <TextField
            name={'start-' + id}
            label="Opens (HH:MM)"
            required
            placeholder="09:00"
            slotProps={{ htmlInput: { maxLength: 5 } }}
          />
          <TextField
            name={'end-' + id}
            label="Closes (HH:MM)"
            required
            placeholder="18:00"
            slotProps={{ htmlInput: { maxLength: 5 } }}
          />
          <Button
            type="button"
            aria-label={`Remove window ${index + 1}`}
            onClick={() => remove(id)}
          >
            Remove
          </Button>
        </fieldset>
      ))}
    </div>
  );
}

function readWindows(form: FormData, rows: string[], weekly: boolean) {
  return validateWindows(
    rows.map((row) => ({
      day: weekly ? Number(text(form, 'day-' + row)) : 1,
      startMinute: minute(text(form, 'start-' + row)),
      endMinute: minute(text(form, 'end-' + row)),
    })),
    weekly,
  );
}

export default function VenueHoursPanel({
  venue,
  courts,
  actor,
  reload,
}: {
  venue: Venue;
  courts: Court[];
  actor: string;
  reload: () => void;
}) {
  const [date, setDate] = useState(() => isoDateInZone(venue.venueTimeZone));
  const [weekly, setWeekly] = useState(() => [crypto.randomUUID()]);
  const [exception, setException] = useState(() => [crypto.randomUUID()]);
  const [closed, setClosed] = useState(true);
  const id = venue.venueId;
  const calendar = useQuery({
    queryKey: ['owner-calendar', actor, id, date],
    queryFn: ({ signal }) => venueApi.day(id, date, signal),
    enabled: !!date,
    gcTime: 0,
  });
  const refresh = () => {
    void calendar.refetch();
  };
  return (
    <div className="venue-stack">
      <section className="venue-panel">
        <h2>Calendar preview</h2>
        <TextField
          label="Preview date"
          type="date"
          value={date}
          onChange={(event) => setDate(event.target.value)}
          slotProps={{ inputLabel: { shrink: true } }}
        />
        {calendar.isFetching && <p role="status">Loading calendar…</p>}
        {calendar.isError && <Alert severity="error">Unable to load the calendar.</Alert>}
        {calendar.data && (
          <>
            <p>
              {calendar.data.timeZone}
              {calendar.data.exception ? ' · Date exception' : ' · Weekly hours'}
            </p>
            {calendar.data.hours.length ? (
              <ul>
                {calendar.data.hours.map((row) => (
                  <li key={row.startMinute}>
                    {display(row.startMinute)}–{display(row.endMinute)}
                  </li>
                ))}
              </ul>
            ) : (
              <p>Closed on this date.</p>
            )}
            {calendar.data.closures.map((closure) => (
              <Form
                key={closure.id}
                label="Cancel closure"
                submit={async () => {
                  await venueApi.cancelClosure(id, closure.id);
                  refresh();
                }}
              >
                <p>
                  {closure.reason} ·{' '}
                  {new Date(closure.startsAt).toLocaleString(undefined, {
                    timeZone: venue.venueTimeZone,
                  })}
                  –
                  {new Date(closure.endsAt).toLocaleString(undefined, {
                    timeZone: venue.venueTimeZone,
                  })}
                </p>
              </Form>
            ))}
          </>
        )}
      </section>
      <section className="venue-panel">
        <h2>Weekly opening hours</h2>
        <p>An earlier closing time rolls into the next day. Use 24:00 for midnight.</p>
        <Form
          label="Save weekly hours"
          submit={async (form) => {
            const effectiveFrom = text(form, 'effectiveFrom');
            await venueApi.weekly(id, { effectiveFrom, windows: readWindows(form, weekly, true) });
            setDate(effectiveFrom);
            if (date === effectiveFrom) refresh();
          }}
        >
          <TextField
            label="Effective from"
            name="effectiveFrom"
            type="date"
            required
            defaultValue={date}
            slotProps={{ inputLabel: { shrink: true } }}
          />
          <Windows
            weekly
            rows={weekly}
            remove={(row) => setWeekly((values) => values.filter((value) => value !== row))}
          />
          <Button
            type="button"
            disabled={weekly.length >= 70}
            onClick={() => setWeekly((rows) => [...rows, crypto.randomUUID()])}
          >
            Add weekly window
          </Button>
        </Form>
      </section>
      <section className="venue-panel">
        <h2>Date exception</h2>
        <Form
          label="Save date exception"
          submit={async (form) => {
            const day = text(form, 'exceptionDate');
            if (!closed && !exception.length)
              throw new Error('Add an opening window or mark the day closed.');
            const intervals = closed
              ? []
              : readWindows(form, exception, false).map(({ startMinute, endMinute }) => ({
                  startMinute,
                  endMinute,
                }));
            await venueApi.exception(id, day, { closed, intervals });
            setDate(day);
            if (date === day) refresh();
          }}
        >
          <TextField
            label="Exception date"
            name="exceptionDate"
            type="date"
            required
            defaultValue={date}
            slotProps={{ inputLabel: { shrink: true } }}
          />
          <FormControlLabel
            label="Closed all day"
            control={<Checkbox checked={closed} onChange={(_, checked) => setClosed(checked)} />}
          />
          {!closed && (
            <>
              <Windows
                weekly={false}
                rows={exception}
                remove={(row) => setException((values) => values.filter((value) => value !== row))}
              />
              <Button
                type="button"
                disabled={exception.length >= 24}
                onClick={() => setException((rows) => [...rows, crypto.randomUUID()])}
              >
                Add exception window
              </Button>
            </>
          )}
        </Form>
      </section>
      <section className="venue-panel">
        <h2>Maintenance closure</h2>
        <Form
          label="Add closure"
          submit={async (form) => {
            const startsAt = text(form, 'startsAt'),
              endsAt = text(form, 'endsAt');
            const hasOffset = /(?:Z|[+-]\d{2}:\d{2})$/i;
            if (
              !hasOffset.test(startsAt) ||
              !hasOffset.test(endsAt) ||
              !Number.isFinite(Date.parse(startsAt)) ||
              !Number.isFinite(Date.parse(endsAt)) ||
              Date.parse(startsAt) >= Date.parse(endsAt)
            ) {
              throw new Error('Enter an increasing time range with explicit UTC offsets.');
            }
            await venueApi.closure(id, {
              startsAt,
              endsAt,
              reason: text(form, 'reason'),
              courtId: text(form, 'courtId') || undefined,
            });
            refresh();
          }}
        >
          <TextField name="courtId" label="Resource" select defaultValue="">
            <MenuItem value="">Entire venue</MenuItem>
            {courts.map((court) => (
              <MenuItem key={court.courtId} value={court.courtId}>
                {court.name}
              </MenuItem>
            ))}
          </TextField>
          <TextField
            name="reason"
            label="Reason"
            required
            slotProps={{ htmlInput: { maxLength: 160 } }}
          />
          <TextField
            name="startsAt"
            label="Starts at"
            required
            placeholder="2030-06-10T09:00:00+05:30"
          />
          <TextField
            name="endsAt"
            label="Ends at"
            required
            placeholder="2030-06-10T11:00:00+05:30"
          />
        </Form>
      </section>
      <section className="venue-panel">
        <h2>Time zone</h2>
        <Form
          label="Save time zone"
          submit={async (form) => {
            const zone = text(form, 'timeZone');
            try {
              new Intl.DateTimeFormat('en', { timeZone: zone });
            } catch {
              throw new Error('Enter a valid IANA time zone.');
            }
            await venueApi.zone(id, zone);
            reload();
            refresh();
          }}
        >
          <TextField
            name="timeZone"
            label="Venue time zone"
            required
            defaultValue={venue.venueTimeZone}
            helperText="Change before adding calendar records."
          />
        </Form>
      </section>
    </div>
  );
}

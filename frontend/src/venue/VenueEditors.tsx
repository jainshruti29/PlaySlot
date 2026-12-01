import { useEffect, useRef, useState } from 'react';
import type { FormEvent, ReactNode } from 'react';
import { Alert, Button, Checkbox, FormControlLabel, MenuItem, TextField } from '@mui/material';
import { ApiError } from '../api/client';
import { text } from './forms';
import { venueApi } from './venueApi';
import type { Court, Options, Photo, Venue } from './venueApi';

export function Form({
  label,
  children,
  submit,
}: {
  label: string;
  children: ReactNode;
  submit: (data: FormData) => Promise<unknown>;
}) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [done, setDone] = useState(false);
  const running = useRef(false);
  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (running.current) return;
    const data = new FormData(event.currentTarget);
    running.current = true;
    setBusy(true);
    setDone(false);
    setError('');
    try {
      await submit(data);
      setDone(true);
    } catch (failure) {
      setError(
        failure instanceof ApiError && failure.code === 'VERSION_CONFLICT'
          ? 'This record changed. Refresh the page data before saving again.'
          : failure instanceof Error
            ? failure.message
            : 'Unable to save. Try again.',
      );
    } finally {
      running.current = false;
      setBusy(false);
    }
  }
  return (
    <form className="venue-form" onSubmit={(event) => void onSubmit(event)} aria-busy={busy}>
      {children}
      {error && (
        <Alert role="alert" severity="error">
          {error}
        </Alert>
      )}
      {done && (
        <Alert role="status" severity="success">
          Saved.
        </Alert>
      )}
      <Button type="submit" variant="contained" loading={busy}>
        {label}
      </Button>
    </form>
  );
}

export function VenueDetails({
  venue,
  options,
  saved,
}: {
  venue?: Venue;
  options: Options;
  saved: (venue: Venue) => void;
}) {
  const address = venue?.address;
  return (
    <Form
      label={venue ? 'Save venue details' : 'Create venue draft'}
      submit={async (form) => {
        const name = text(form, 'name');
        const line1 = text(form, 'line1');
        const locality = text(form, 'locality');
        const region = text(form, 'region');
        const postalCode = text(form, 'postalCode');
        const countryCode = text(form, 'countryCode').toUpperCase();
        const latitude = Number(text(form, 'latitude'));
        const longitude = Number(text(form, 'longitude'));
        if (
          !name ||
          !line1 ||
          !locality ||
          !region ||
          !postalCode ||
          !/^[A-Z]{2}$/.test(countryCode)
        ) {
          throw new Error('Complete the required address and venue fields.');
        }
        if (countryCode === 'IN' && !/^[1-9][0-9]{5}$/.test(postalCode))
          throw new Error('Enter a valid Indian PIN code.');
        if (
          !text(form, 'latitude') ||
          !text(form, 'longitude') ||
          !Number.isFinite(latitude) ||
          !Number.isFinite(longitude) ||
          Math.abs(latitude) > 90 ||
          Math.abs(longitude) > 180
        )
          throw new Error('Enter valid latitude and longitude.');
        const details = {
          name,
          address: {
            line1,
            line2: text(form, 'line2') || undefined,
            locality,
            region,
            postalCode,
            countryCode,
          },
          latitude,
          longitude,
          amenities: form.getAll('amenity').map(String),
        };
        const result = venue
          ? await venueApi.update(venue.venueId, { ...details, expectedVersion: venue.version })
          : await venueApi.create({ ...details, venueTimeZone: text(form, 'timeZone') });
        saved(result);
      }}
    >
      <div className="venue-fields">
        <TextField
          label="Venue name"
          name="name"
          defaultValue={venue?.name}
          required
          slotProps={{ htmlInput: { maxLength: 120 } }}
        />
        <TextField
          label="Address line 1"
          name="line1"
          defaultValue={address?.line1}
          required
          slotProps={{ htmlInput: { maxLength: 120 } }}
        />
        <TextField
          label="Address line 2"
          name="line2"
          defaultValue={address?.line2 ?? ''}
          slotProps={{ htmlInput: { maxLength: 120 } }}
        />
        <TextField
          label="City or locality"
          name="locality"
          defaultValue={address?.locality}
          required
          slotProps={{ htmlInput: { maxLength: 80 } }}
        />
        <TextField
          label="State or region"
          name="region"
          defaultValue={address?.region}
          required
          slotProps={{ htmlInput: { maxLength: 80 } }}
        />
        <TextField
          label="Postal code"
          name="postalCode"
          defaultValue={address?.postalCode}
          required
          slotProps={{ htmlInput: { maxLength: 20 } }}
        />
        <TextField
          label="Country code"
          name="countryCode"
          defaultValue={address?.countryCode ?? 'IN'}
          required
          slotProps={{ htmlInput: { maxLength: 2 } }}
        />
        <TextField
          label="Latitude"
          name="latitude"
          type="number"
          defaultValue={venue?.latitude}
          required
          slotProps={{ htmlInput: { step: 'any', min: -90, max: 90 } }}
        />
        <TextField
          label="Longitude"
          name="longitude"
          type="number"
          defaultValue={venue?.longitude}
          required
          slotProps={{ htmlInput: { step: 'any', min: -180, max: 180 } }}
        />
        {!venue && (
          <TextField
            label="Venue time zone"
            name="timeZone"
            defaultValue="Asia/Kolkata"
            required
            helperText="IANA name, such as Asia/Kolkata."
          />
        )}
      </div>
      <fieldset className="venue-choices">
        <legend>Amenities</legend>
        {options.amenities.map((code) => (
          <FormControlLabel
            key={code}
            control={
              <Checkbox
                name="amenity"
                value={code}
                defaultChecked={venue?.amenities.includes(code)}
              />
            }
            label={code.toLowerCase().replaceAll('_', ' ')}
          />
        ))}
      </fieldset>
    </Form>
  );
}

export function CourtEditor({
  id,
  court,
  options,
  saved,
}: {
  id: string;
  court?: Court;
  options: Options;
  saved: () => void;
}) {
  return (
    <Form
      label={court ? 'Save resource' : 'Add resource'}
      submit={async (form) => {
        const sportIds = form.getAll('sport').map(String);
        const name = text(form, 'name');
        if (!name || !sportIds.length)
          throw new Error('Enter a resource name and select at least one sport.');
        const indoor = text(form, 'indoor');
        const capacity = text(form, 'capacity');
        await venueApi.saveCourt(id, court?.courtId, {
          name,
          sportIds,
          status: text(form, 'status'),
          resourceType: text(form, 'type'),
          surface: text(form, 'surface') || undefined,
          capacity: capacity ? Number(capacity) : undefined,
          indoor: indoor ? indoor === 'indoor' : undefined,
          expectedVersion: court?.version,
        });
        saved();
      }}
    >
      <div className="venue-fields">
        <TextField
          label="Resource name"
          name="name"
          defaultValue={court?.name}
          required
          slotProps={{ htmlInput: { maxLength: 120 } }}
        />
        <TextField
          select
          label="Resource type"
          name="type"
          defaultValue={court?.resourceType ?? 'COURT'}
        >
          <MenuItem value="COURT">Court</MenuItem>
          <MenuItem value="TURF">Turf</MenuItem>
        </TextField>
        <TextField
          label="Surface"
          name="surface"
          defaultValue={court?.surface ?? ''}
          slotProps={{ htmlInput: { maxLength: 80 } }}
        />
        <TextField
          label="Capacity"
          name="capacity"
          type="number"
          defaultValue={court?.capacity ?? ''}
          slotProps={{ htmlInput: { min: 1, max: 10000 } }}
        />
        <TextField
          select
          label="Placement"
          name="indoor"
          defaultValue={court?.indoor == null ? '' : court.indoor ? 'indoor' : 'outdoor'}
        >
          <MenuItem value="">Unspecified</MenuItem>
          <MenuItem value="indoor">Indoor</MenuItem>
          <MenuItem value="outdoor">Outdoor</MenuItem>
        </TextField>
        <TextField
          select
          label="Operational status"
          name="status"
          defaultValue={court?.status ?? 'ACTIVE'}
        >
          <MenuItem value="ACTIVE">Active</MenuItem>
          <MenuItem value="INACTIVE">Inactive</MenuItem>
          {court && <MenuItem value="RETIRED">Retired (permanent)</MenuItem>}
        </TextField>
      </div>
      <fieldset className="venue-choices">
        <legend>Sports</legend>
        {options.sports.map((sport) => (
          <FormControlLabel
            key={sport.id}
            control={
              <Checkbox
                name="sport"
                value={sport.id}
                defaultChecked={court?.sportIds.includes(sport.id)}
              />
            }
            label={sport.name}
          />
        ))}
      </fieldset>
    </Form>
  );
}

function PhotoPreview({ venueId, photo }: { venueId: string; photo: Photo }) {
  const [url, setUrl] = useState('');
  const [failed, setFailed] = useState(false);
  useEffect(() => {
    const controller = new AbortController();
    let objectUrl = '';
    void venueApi
      .photo(venueId, photo.mediaId, controller.signal)
      .then((blob) => {
        if (controller.signal.aborted) return;
        objectUrl = URL.createObjectURL(blob);
        setUrl(objectUrl);
      })
      .catch(() => {
        if (!controller.signal.aborted) setFailed(true);
      });
    return () => {
      controller.abort();
      if (objectUrl) URL.revokeObjectURL(objectUrl);
    };
  }, [venueId, photo.mediaId]);
  return (
    <figure>
      {url ? (
        <img src={url} alt={photo.altText} />
      ) : (
        <p role="status">{failed ? 'Preview unavailable' : 'Loading preview…'}</p>
      )}
      <figcaption>{photo.altText}</figcaption>
    </figure>
  );
}

export function VenuePhotos({ venue, refresh }: { venue: Venue; refresh: () => void }) {
  const pending = useRef<{ identity: string; key: string } | null>(null);
  const canUpload =
    venue.publicationState !== 'PUBLISHED' &&
    !['IN_REVIEW', 'SUSPENDED'].includes(venue.approvalState) &&
    venue.media.length < 12;
  return (
    <>
      <div className="venue-photos">
        {venue.media.map((photo) => (
          <PhotoPreview key={photo.mediaId} photo={photo} venueId={venue.venueId} />
        ))}
      </div>
      {canUpload ? (
        <Form
          label="Upload photo"
          submit={async (form) => {
            const photo = form.get('photo');
            const altText = text(form, 'altText');
            if (
              !(photo instanceof File) ||
              !photo.size ||
              photo.size > 8 * 1024 * 1024 ||
              !['image/png', 'image/jpeg'].includes(photo.type)
            ) {
              throw new Error('Choose a PNG or JPEG under 8 MiB.');
            }
            if (!altText) throw new Error('Describe the photo for screen reader users.');
            const identity = JSON.stringify([photo.name, photo.size, photo.lastModified, altText]);
            if (pending.current?.identity !== identity)
              pending.current = { identity, key: crypto.randomUUID() };
            form.set('altText', altText);
            await venueApi.upload(venue.venueId, form, pending.current.key);
            pending.current = null;
            refresh();
          }}
        >
          <label className="venue-file">
            Photo <input name="photo" type="file" accept="image/jpeg,image/png" required />
          </label>
          <TextField
            name="altText"
            label="Photo description"
            required
            helperText="PNG or JPEG, up to 8 MiB."
            slotProps={{ htmlInput: { maxLength: 160 } }}
          />
        </Form>
      ) : (
        <p>Photos can be added to editable private venues with fewer than 12 photos.</p>
      )}
    </>
  );
}

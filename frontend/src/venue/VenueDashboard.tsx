import { useState } from 'react';
import { useMutation, useQuery } from '@tanstack/react-query';
import { Alert, Button, Chip, MenuItem, TextField } from '@mui/material';
import { ApiError } from '../api/client';
import { session, useSession } from '../auth/session';
import { CourtEditor, Form, VenueDetails, VenuePhotos } from './VenueEditors';
import VenueHoursPanel from './VenueHoursPanel';
import OwnerOverview from './OwnerOverview';
import OwnerCalendarPanel from './OwnerCalendarPanel';
import { venueApi } from './venueApi';

function Onboarding({ actor }: { actor: string }) {
  const application = useQuery({
    queryKey: ['owner-application', actor],
    gcTime: 0,
    queryFn: async ({ signal }) => {
      try {
        return await venueApi.onboarding(signal);
      } catch (error) {
        if (error instanceof ApiError && error.status === 404) return null;
        throw error;
      }
    },
  });
  const checkApproval = useMutation({
    mutationFn: async () => {
      const profile = await session.reloadProfile();
      if (profile && !profile.platformRoles.includes('PARTNER')) {
        await application.refetch({ throwOnError: true });
      }
    },
  });
  return (
    <section className="venue-panel">
      <h2>Venue partner access</h2>
      {application.isPending ? (
        <p role="status">Checking your application…</p>
      ) : application.isError ? (
        <Alert severity="error">Unable to load your application.</Alert>
      ) : application.data ? (
        <>
          <p>Application status: {application.data.status.toLowerCase()}.</p>
          {checkApproval.isError && (
            <Alert severity="error">Unable to check approval. Try again.</Alert>
          )}
          <Button loading={checkApproval.isPending} onClick={() => checkApproval.mutate()}>
            Check approval again
          </Button>
        </>
      ) : (
        <Form
          label="Apply to manage venues"
          submit={async () => {
            await venueApi.apply();
            await application.refetch();
          }}
        >
          <p>An administrator reviews applications before venue configuration opens.</p>
        </Form>
      )}
    </section>
  );
}

function Workspace({ actor }: { actor: string }) {
  const [selection, setSelection] = useState('');
  const [adding, setAdding] = useState(false);
  const [panel, setPanel] = useState<
    'Overview' | 'Calendar' | 'Details' | 'Courts & sports' | 'Photos' | 'Operating hours'
  >('Details');
  const venues = useQuery({
    queryKey: ['owner-venues', actor],
    gcTime: 0,
    queryFn: ({ signal }) => venueApi.venues(signal),
  });
  const options = useQuery({
    queryKey: ['owner-options', actor],
    gcTime: 0,
    queryFn: ({ signal }) => venueApi.options(signal),
  });
  const selected = venues.data?.some((venue) => venue.venueId === selection)
    ? selection
    : (venues.data?.[0]?.venueId ?? '');
  const detail = useQuery({
    queryKey: ['owner-venue', actor, selected],
    gcTime: 0,
    enabled: !!selected && !adding,
    queryFn: ({ signal }) => venueApi.venue(selected, signal),
  });
  const courts = useQuery({
    queryKey: ['owner-courts', actor, selected],
    gcTime: 0,
    enabled: !!selected && !adding,
    queryFn: ({ signal }) => venueApi.courts(selected, signal),
  });
  const venue = detail.data;
  const refresh = () => {
    void venues.refetch();
    if (selected) void detail.refetch();
  };
  const refreshCourts = () => {
    void courts.refetch();
  };
  const actions =
    venue?.publicationState === 'PUBLISHED'
      ? [{ action: 'WITHDRAW', label: 'Withdraw venue' }]
      : venue?.approvalState === 'APPROVED'
        ? [{ action: 'PUBLISH', label: 'Publish venue' }]
        : venue && ['NOT_SUBMITTED', 'CHANGES_REQUESTED'].includes(venue.approvalState)
          ? [{ action: 'SUBMIT', label: 'Submit for review' }]
          : [];
  const canEdit =
    venue &&
    venue.publicationState !== 'PUBLISHED' &&
    !['IN_REVIEW', 'SUSPENDED'].includes(venue.approvalState);
  if (venues.isPending || options.isPending) return <p role="status">Loading venue workspace…</p>;
  if (venues.isError || options.isError || !options.data)
    return (
      <Alert
        severity="error"
        action={
          <Button
            onClick={() => {
              void venues.refetch();
              void options.refetch();
            }}
          >
            Retry
          </Button>
        }
      >
        Unable to load your venues or catalog.
      </Alert>
    );
  return (
    <div className="venue-stack">
      <div className="venue-toolbar">
        {!!venues.data?.length && (
          <TextField
            select
            size="small"
            label="Select venue"
            value={selected}
            onChange={(event) => {
              setSelection(event.target.value);
              setAdding(false);
              setPanel('Details');
            }}
          >
            {venues.data.map((item) => (
              <MenuItem key={item.venueId} value={item.venueId}>
                {item.name}
              </MenuItem>
            ))}
          </TextField>
        )}
        <Button variant="outlined" onClick={() => setAdding(!adding)}>
          {adding ? 'Cancel draft' : 'New venue'}
        </Button>
      </div>
      {adding || !selected ? (
        <section className="venue-panel">
          <h2>Create a venue draft</h2>
          <VenueDetails
            options={options.data}
            saved={(draft) => {
              setSelection(draft.venueId);
              setPanel('Details');
              setAdding(false);
              void venues.refetch();
            }}
          />
        </section>
      ) : detail.isPending ? (
        <p role="status">Loading venue details…</p>
      ) : detail.isError || !venue ? (
        <Alert
          severity="error"
          action={<Button onClick={() => void detail.refetch()}>Retry</Button>}
        >
          Unable to load venue details.
        </Alert>
      ) : (
        <>
          <section className="venue-banner">
            <div>
              <h2>{venue.name}</h2>
              <p>
                {venue.address.locality}, {venue.address.region} · {venue.venueTimeZone}
              </p>
            </div>
            <div className="venue-badges">
              <Chip label={venue.publicationState.toLowerCase().replaceAll('_', ' ')} />
              <Chip
                variant="outlined"
                label={venue.approvalState.toLowerCase().replaceAll('_', ' ')}
              />
            </div>
          </section>
          <nav className="venue-tabs" aria-label="Venue configuration">
            {(
              [
                'Overview',
                'Calendar',
                'Details',
                'Courts & sports',
                'Photos',
                'Operating hours',
              ] as const
            ).map((tab) => (
              <Button
                key={tab}
                aria-pressed={tab === panel}
                variant={tab === panel ? 'contained' : 'text'}
                onClick={() => setPanel(tab)}
              >
                {tab}
              </Button>
            ))}
            <Button
              onClick={() => {
                refresh();
                refreshCourts();
              }}
            >
              Refresh data
            </Button>
          </nav>
          {panel === 'Overview' && (
            <OwnerOverview key={selected} venueId={selected} actor={actor} />
          )}
          {panel === 'Calendar' && (
            <OwnerCalendarPanel key={selected} venue={venue} actor={actor} />
          )}
          {panel === 'Details' && (
            <section className="venue-panel">
              <h2>Venue details and amenities</h2>
              {canEdit ? (
                <VenueDetails
                  key={venue.venueId + ':' + venue.version}
                  venue={venue}
                  options={options.data}
                  saved={refresh}
                />
              ) : (
                <>
                  <p>
                    {venue.address.line1}, {venue.address.locality}, {venue.address.postalCode}
                  </p>
                  <p>
                    {venue.amenities.length ? venue.amenities.join(', ') : 'No amenities selected.'}
                  </p>
                  <p>Details can be edited while the venue is private and outside review.</p>
                </>
              )}
              {actions.map(({ action, label }) => (
                <Form
                  key={action}
                  label={label}
                  submit={async () => {
                    await venueApi.lifecycle(venue.venueId, {
                      action,
                      expectedVersion: venue.version,
                    });
                    refresh();
                  }}
                >
                  <p>
                    {action === 'PUBLISH'
                      ? 'Publication requires at least one active resource.'
                      : action === 'WITHDRAW'
                        ? 'Withdrawal hides the public venue listing.'
                        : 'A designated reviewer must approve the venue before publication.'}
                  </p>
                </Form>
              ))}
            </section>
          )}
          {panel === 'Courts & sports' && (
            <div className="venue-stack">
              {courts.isPending && <p role="status">Loading resources…</p>}
              {courts.isError && <Alert severity="error">Unable to load resources.</Alert>}
              {courts.data?.map((court) => (
                <section className="venue-panel" key={court.courtId + ':' + court.version}>
                  <h2>{court.name}</h2>
                  {court.status === 'RETIRED' ? (
                    <p>Retired resource</p>
                  ) : (
                    <CourtEditor
                      id={selected}
                      court={court}
                      options={options.data}
                      saved={refreshCourts}
                    />
                  )}
                </section>
              ))}
              <section className="venue-panel">
                <h2>Add a court or turf</h2>
                <CourtEditor id={selected} options={options.data} saved={refreshCourts} />
              </section>
            </div>
          )}
          {panel === 'Photos' && (
            <section className="venue-panel">
              <h2>Venue photos</h2>
              <VenuePhotos key={selected} venue={venue} refresh={refresh} />
            </section>
          )}
          {panel === 'Operating hours' && (
            <VenueHoursPanel
              key={selected}
              venue={venue}
              courts={courts.data ?? []}
              actor={actor}
              reload={refresh}
            />
          )}
        </>
      )}
    </div>
  );
}

export default function VenueDashboard() {
  const { profile } = useSession();
  if (!profile) return null;
  return (
    <section className="venue-dashboard" aria-labelledby="venue-dashboard-title">
      <h1 id="venue-dashboard-title">Venue management</h1>
      {profile.platformRoles.includes('PARTNER') ? (
        <Workspace key={profile.accountId} actor={profile.accountId} />
      ) : (
        <Onboarding key={profile.accountId} actor={profile.accountId} />
      )}
    </section>
  );
}

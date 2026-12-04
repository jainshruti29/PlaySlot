import { Alert, Button } from '@mui/material';
import { useQuery } from '@tanstack/react-query';
import { Link, useNavigate, useParams } from 'react-router';
import { ApiError } from '../api/client';
import { fetchVenueDetails, publicPhotoUrl, venueIdPattern } from './discoveryApi';
import SlotSelection from './SlotSelection';

const currency = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' });

function amenityLabel(code: string) {
  return code
    .toLowerCase()
    .replaceAll('_', ' ')
    .replace(/^./, (first) => first.toUpperCase());
}

export default function VenueDetailsPage() {
  const navigate = useNavigate();
  const { venueId = '' } = useParams();
  const validId = venueIdPattern.test(venueId);
  const details = useQuery({
    queryKey: ['discovery', 'venue-detail', venueId],
    queryFn: ({ signal }) => fetchVenueDetails(venueId, signal),
    enabled: validId,
    gcTime: 0,
  });
  const missing = !validId || (details.error instanceof ApiError && details.error.status === 404);
  const venue = details.data;
  const sports = venue ? [...new Set(venue.courts.flatMap((court) => court.sports))].sort() : [];

  return (
    <div className="venue-details">
      <Button component={Link} to="/" className="venue-details-back">
        Back to discovery
      </Button>
      {missing ? (
        <section>
          <h1>Venue unavailable</h1>
          <p>This venue is no longer available in discovery.</p>
        </section>
      ) : details.isPending ? (
        <p role="status">Loading venue details…</p>
      ) : details.isError ? (
        <Alert
          severity="error"
          action={<Button onClick={() => void details.refetch()}>Retry</Button>}
        >
          Venue details are temporarily unavailable.
        </Alert>
      ) : (
        venue && (
          <>
            <header className="venue-details-heading">
              <h1>{venue.name}</h1>
              <p>{venue.address}</p>
              <p className="discovery-price">
                {venue.indicativePricePaise === null
                  ? 'Indicative pricing is unavailable.'
                  : `From ${currency.format(venue.indicativePricePaise / 100)} / hour · Indicative price`}
              </p>
            </header>
            <SlotSelection
              key={venueId}
              venueId={venueId}
              zone={venue.venueTimeZone}
              courts={venue.courts}
              onCheckout={(courtId, sportId, slotIds) => {
                const params = new URLSearchParams({
                  venue: venueId,
                  court: courtId,
                  sport: sportId,
                });
                for (const slotId of slotIds) params.append('slot', slotId);
                navigate(`/checkout?${params}`);
              }}
            />
            <section aria-labelledby="venue-photos-heading">
              <h2 id="venue-photos-heading">Photos</h2>
              {venue.media.length ? (
                <ul className="venue-photo-grid">
                  {venue.media.map((photo) => (
                    <li key={photo.mediaId}>
                      <img
                        src={publicPhotoUrl(venueId, photo.mediaId)}
                        alt={photo.altText}
                        loading="lazy"
                      />
                    </li>
                  ))}
                </ul>
              ) : (
                <p>No venue photos yet.</p>
              )}
            </section>
            <div className="venue-details-columns">
              <section aria-labelledby="venue-sports-heading">
                <h2 id="venue-sports-heading">Sports</h2>
                {sports.length ? (
                  <ul>
                    {sports.map((sport) => (
                      <li key={sport}>{sport}</li>
                    ))}
                  </ul>
                ) : (
                  <p>No sports are currently listed.</p>
                )}
              </section>
              <section aria-labelledby="venue-amenities-heading">
                <h2 id="venue-amenities-heading">Amenities</h2>
                {venue.amenities.length ? (
                  <ul>
                    {venue.amenities.map((code) => (
                      <li key={code}>{amenityLabel(code)}</li>
                    ))}
                  </ul>
                ) : (
                  <p>No amenities are currently listed.</p>
                )}
              </section>
            </div>
            <section aria-labelledby="venue-courts-heading">
              <h2 id="venue-courts-heading">Courts and turfs</h2>
              {venue.courts.length ? (
                <ul className="discovery-venues">
                  {venue.courts.map((court) => (
                    <li key={court.courtId}>
                      <article>
                        <h3>{court.name}</h3>
                        <p>
                          {[
                            court.resourceType === 'TURF' ? 'Turf' : 'Court',
                            court.surface,
                            court.indoor === null ? null : court.indoor ? 'Indoor' : 'Outdoor',
                            court.capacity === null ? null : `Capacity ${court.capacity}`,
                          ]
                            .filter(Boolean)
                            .join(' · ')}
                        </p>
                        <p>{court.sports.join(', ')}</p>
                      </article>
                    </li>
                  ))}
                </ul>
              ) : (
                <p>No courts or turfs are currently listed.</p>
              )}
            </section>
          </>
        )
      )}
    </div>
  );
}

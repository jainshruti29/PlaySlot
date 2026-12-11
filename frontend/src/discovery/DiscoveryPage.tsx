import { lazy, Suspense, useCallback, useRef, useState } from 'react';
import type { FormEvent } from 'react';
import { useQuery } from '@tanstack/react-query';
import MyLocationRounded from '@mui/icons-material/MyLocationRounded';
import LocationOnOutlined from '@mui/icons-material/LocationOnOutlined';
import SearchRounded from '@mui/icons-material/SearchRounded';
import SportsTennisRounded from '@mui/icons-material/SportsTennisRounded';
import { Alert, Button } from '@mui/material';
import { Link } from 'react-router';
import { fetchSports, searchVenues } from './discoveryApi';
import type { Coordinates, DiscoverySearch } from './discoveryApi';
import './discovery.css';

const VenueMap = lazy(() => import('./VenueMap'));

const cities = [
  { label: 'Bengaluru', latitude: 12.9716, longitude: 77.5946 },
  { label: 'Chennai', latitude: 13.0827, longitude: 80.2707 },
  { label: 'Delhi', latitude: 28.6139, longitude: 77.209 },
  { label: 'Hyderabad', latitude: 17.385, longitude: 78.4867 },
  { label: 'Mumbai', latitude: 19.076, longitude: 72.8777 },
  { label: 'Pune', latitude: 18.5204, longitude: 73.8567 },
];

const currency = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' });
const kilometers = new Intl.NumberFormat('en-IN', { maximumFractionDigits: 1 });

export default function DiscoveryPage() {
  const [city, setCity] = useState('');
  const [current, setCurrent] = useState<Coordinates>();
  const [radiusMeters, setRadiusMeters] = useState(10000);
  const [sportId, setSportId] = useState('');
  const [locationMessage, setLocationMessage] = useState('');
  const [locating, setLocating] = useState(false);
  const [search, setSearch] = useState<DiscoverySearch & { label: string }>();
  const [selectedId, setSelectedId] = useState<string>();
  const selectMarker = useCallback((id: string, revealResult = true) => {
    setSelectedId(id);
    if (revealResult) {
      document.getElementById(`discovery-result-${id}`)?.scrollIntoView({ block: 'nearest' });
    }
  }, []);
  const requestVersion = useRef(0);
  const locationField = useRef<HTMLSelectElement>(null);
  const sports = useQuery({
    queryKey: ['discovery', 'sports'],
    queryFn: ({ signal }) => fetchSports(signal),
  });
  const results = useQuery({
    queryKey: ['discovery', 'venues', search],
    queryFn: ({ signal }) => {
      if (!search) throw new Error('Choose a location before searching.');
      const { latitude, longitude, radiusMeters, sportId } = search;
      return searchVenues({ latitude, longitude, radiusMeters, sportId }, signal);
    },
    enabled: Boolean(search),
    gcTime: 0,
  });

  function useCurrentLocation() {
    const version = ++requestVersion.current;
    const fallback = (message: string) => {
      if (version !== requestVersion.current) return;
      setLocating(false);
      setLocationMessage(message);
      locationField.current?.focus();
    };
    if (!navigator.geolocation) {
      fallback('Device location is unavailable. Choose a city to search.');
      return;
    }
    setLocating(true);
    setLocationMessage('');
    navigator.geolocation.getCurrentPosition(
      ({ coords }) => {
        if (version !== requestVersion.current) return;
        setCurrent({ latitude: coords.latitude, longitude: coords.longitude });
        setCity('current');
        setLocating(false);
      },
      ({ code }) => {
        fallback(
          code === 1
            ? 'Location permission was denied. Choose a city to search.'
            : 'We could not get your location. Choose a city to search.',
        );
      },
      { timeout: 8000, maximumAge: 60000 },
    );
  }

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const selected = cities.find(({ label }) => label === city);
    const origin = city === 'current' ? current : selected;
    if (!origin) {
      setLocationMessage('Choose a city to search.');
      locationField.current?.focus();
      return;
    }
    const activeSport = sports.data?.some(({ id }) => id === sportId) ? sportId : '';
    const nextSearch = {
      latitude: origin.latitude,
      longitude: origin.longitude,
      label: selected?.label ?? 'Current location',
      radiusMeters,
      sportId: activeSport,
    };
    if (
      search?.latitude === nextSearch.latitude &&
      search.longitude === nextSearch.longitude &&
      search.radiusMeters === nextSearch.radiusMeters &&
      search.sportId === nextSearch.sportId &&
      search.label === nextSearch.label
    ) {
      void results.refetch();
    } else {
      setSelectedId(undefined);
      setSearch(nextSearch);
    }
  }

  return (
    <div className="discovery">
      <section className="discovery-hero" aria-labelledby="discovery-heading">
        <img src={`${import.meta.env.BASE_URL}court-banner.jpg`} alt="" />
        <div className="discovery-hero-copy">
          <h1 id="discovery-heading">Find your next court.</h1>
          <p>Explore sports venues near you.</p>
        </div>
      </section>

      <form className="discovery-form" onSubmit={submit} aria-label="Find sports venues">
        <div className="discovery-controls">
          <div className="discovery-field">
            <label htmlFor="discovery-city">Location</label>
            <select
              id="discovery-city"
              ref={locationField}
              value={city}
              aria-describedby={locationMessage ? 'discovery-location-message' : undefined}
              onChange={(event) => {
                requestVersion.current++;
                setCity(event.target.value);
                setLocating(false);
                setLocationMessage('');
              }}
            >
              <option value="">Choose a city</option>
              {current && <option value="current">Current location</option>}
              {cities.map(({ label }) => (
                <option key={label}>{label}</option>
              ))}
            </select>
          </div>
          <Button
            type="button"
            startIcon={<MyLocationRounded />}
            onClick={useCurrentLocation}
            disabled={locating}
          >
            {locating ? 'Finding location…' : 'Use my location'}
          </Button>
          <div className="discovery-field">
            <label htmlFor="discovery-radius">Distance</label>
            <select
              id="discovery-radius"
              value={radiusMeters}
              onChange={(event) => setRadiusMeters(Number(event.target.value))}
            >
              {[5, 10, 25, 50].map((km) => (
                <option key={km} value={km * 1000}>
                  Within {km} km
                </option>
              ))}
            </select>
          </div>
          <Button type="submit" variant="contained" startIcon={<SearchRounded />}>
            Search venues
          </Button>
        </div>
        {locationMessage && (
          <p id="discovery-location-message" className="discovery-message" role="status">
            {locationMessage}
          </p>
        )}
        <fieldset>
          <legend>Sports</legend>
          <div className="discovery-sports">
            <Button type="button" aria-pressed={!sportId} onClick={() => setSportId('')}>
              All sports
            </Button>
            {sports.data?.map(({ id, name }) => (
              <Button
                key={id}
                type="button"
                aria-pressed={id === sportId}
                onClick={() => setSportId(id)}
              >
                {name}
              </Button>
            ))}
          </div>
          {sports.isPending && <p role="status">Loading sport categories…</p>}
          {sports.isError && (
            <p role="status">
              Sport categories are unavailable. You can still search all sports.{' '}
              <Button type="button" onClick={() => void sports.refetch()}>
                Retry
              </Button>
            </p>
          )}
        </fieldset>
      </form>

      {search && (
        <section className="discovery-results" aria-labelledby="discovery-results-heading">
          <h2 id="discovery-results-heading">
            Venues near {search.label === 'Current location' ? 'you' : search.label}
          </h2>
          {results.isFetching && <p role="status">Searching nearby venues…</p>}
          {results.isError && (
            <Alert
              severity="error"
              action={<Button onClick={() => void results.refetch()}>Retry</Button>}
            >
              Venue search is unavailable. Please try again.
            </Alert>
          )}
          {!results.isFetching && results.isSuccess && (
            <p role="status">
              {results.data.items.length === 0
                ? 'No venues found. Try another sport, city or distance.'
                : `Showing ${results.data.items.length} ${results.data.items.length === 1 ? 'venue' : 'venues'}${results.data.hasMore ? '. Narrow your search to refine results.' : '.'}`}
            </p>
          )}
          {!!results.data?.items.length && (
            <div className="discovery-map-results">
              <Suspense fallback={<p role="status">Loading map…</p>}>
                <VenueMap
                  venues={results.data.items}
                  selectedId={selectedId}
                  onSelect={selectMarker}
                />
              </Suspense>
              <ul className="discovery-venues discovery-map-list" aria-label="Nearby venues">
                {results.data.items.map((venue, index) => (
                  <li
                    key={venue.venueId}
                    id={`discovery-result-${venue.venueId}`}
                    className={
                      selectedId === venue.venueId ? 'discovery-result-selected' : undefined
                    }
                  >
                    <article>
                      <span className="discovery-venue-icon" aria-hidden="true">
                        <SportsTennisRounded />
                      </span>
                      <h3>
                        {index + 1}. {venue.name}
                      </h3>
                      <p>
                        <LocationOnOutlined aria-hidden="true" fontSize="small" />
                        {venue.distanceMeters < 1000
                          ? `${venue.distanceMeters} m away`
                          : `${kilometers.format(venue.distanceMeters / 1000)} km away`}
                      </p>
                      {venue.indicativePricePaise !== null && (
                        <p className="discovery-price">
                          From {currency.format(venue.indicativePricePaise / 100)} / hour
                        </p>
                      )}
                      <div className="discovery-card-actions">
                        <Button
                          type="button"
                          aria-label={`Show ${venue.name} on map`}
                          aria-pressed={selectedId === venue.venueId}
                          onClick={() => {
                            setSelectedId(venue.venueId);
                            document
                              .getElementById('discovery-map')
                              ?.scrollIntoView({ block: 'nearest' });
                          }}
                        >
                          Show on map
                        </Button>
                        <Button
                          component={Link}
                          to={`/discover/venues/${venue.venueId}`}
                          aria-label={`View details for ${venue.name}`}
                        >
                          View details
                        </Button>
                      </div>
                    </article>
                  </li>
                ))}
              </ul>
            </div>
          )}
        </section>
      )}
    </div>
  );
}

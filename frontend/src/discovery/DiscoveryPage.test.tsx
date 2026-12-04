// @vitest-environment jsdom
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router';
import { afterEach, describe, expect, it, vi } from 'vitest';
import App from '../app/App';
import type { Venue } from './discoveryApi';

vi.mock('./VenueMap', () => ({
  default: ({
    venues,
    selectedId,
    onSelect,
  }: {
    venues: Venue[];
    selectedId?: string;
    onSelect: (id: string) => void;
  }) => (
    <section aria-label="Venue map">
      {venues.map((venue) => (
        <button
          key={venue.venueId}
          type="button"
          aria-pressed={selectedId === venue.venueId}
          onClick={() => onSelect(venue.venueId)}
        >
          Map pin for {venue.name}
        </button>
      ))}
    </section>
  ),
}));

const venueId = '00000000-0000-0000-0000-000000000013';
const tennisId = '00000000-0000-0000-0000-000000000014';
const courtId = '00000000-0000-0000-0000-000000000015';
const venue: Venue = {
  venueId,
  name: 'Lakeside Courts',
  latitude: 12.97,
  longitude: 77.6,
  distanceMeters: 750,
  indicativePricePaise: 42500,
};

const secondVenue: Venue = {
  ...venue,
  venueId: '00000000-0000-0000-0000-000000000016',
  name: 'City Courts',
  distanceMeters: 1000,
};
const visibleResults = { items: [venue, secondVenue], hasMore: true };

function mockApi(search: (request: URL) => Response | Promise<Response>) {
  return vi.stubGlobal(
    'fetch',
    vi.fn((input: string) => {
      const request = new URL(input, 'http://playslot.test');
      switch (request.pathname) {
        case '/actuator/health':
          return Promise.resolve(Response.json({ status: 'UP' }));
        case '/api/v1/venues/' + venueId + '/availability':
          return Promise.resolve(Response.json({ courts: [] }));
        case '/api/v1/discovery/sports':
          return Promise.resolve(Response.json([{ id: tennisId, name: 'Tennis' }]));
        case '/api/v1/discovery/venues':
          return Promise.resolve(search(request));
        case '/api/v1/venues/' + venueId:
          return Promise.resolve(
            Response.json({
              name: venue.name,
              venueTimeZone: 'Asia/Kolkata',
              address: { line1: '1 Lake Road', locality: 'Bengaluru' },
              indicativePricePaise: venue.indicativePricePaise,
              amenities: ['PARKING'],
              media: [],
              courts: [
                {
                  courtId,
                  name: 'Centre Court',
                  resourceType: 'COURT',
                  surface: 'Clay',
                  capacity: 4,
                  indoor: false,
                  sports: ['Tennis'],
                },
              ],
            }),
          );
        default:
          throw new Error('Unexpected request path: ' + request.pathname);
      }
    }),
  );
}

function renderApp() {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false, gcTime: 0 } },
  });
  render(
    <QueryClientProvider client={client}>
      <MemoryRouter>
        <App />
      </MemoryRouter>
    </QueryClientProvider>,
  );
  return userEvent.setup();
}

const scrollDescriptor = Object.getOwnPropertyDescriptor(HTMLElement.prototype, 'scrollIntoView');

afterEach(() => {
  cleanup();
  if (scrollDescriptor) {
    Object.defineProperty(HTMLElement.prototype, 'scrollIntoView', scrollDescriptor);
  } else {
    Reflect.deleteProperty(HTMLElement.prototype, 'scrollIntoView');
  }
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe('customer venue search', () => {
  it('searches with manual location after denial and keeps map selection on return from details', async () => {
    const search = vi.fn<(request: URL) => Response>();
    search.mockImplementation(() => Response.json(visibleResults));
    mockApi(search);
    const deniedPosition = {
      getCurrentPosition: (_success: PositionCallback, failure: PositionErrorCallback) =>
        failure({ code: 1 } as GeolocationPositionError),
    };
    vi.stubGlobal(
      'navigator',
      new Proxy(window.navigator, {
        get: (target, key) =>
          key === 'geolocation' ? deniedPosition : Reflect.get(target, key, target),
      }),
    );
    Object.defineProperty(HTMLElement.prototype, 'scrollIntoView', {
      configurable: true,
      value: vi.fn(),
    });
    const user = renderApp();

    await user.click(screen.getByRole('button', { name: 'Use my location' }));
    expect(
      await screen.findByText('Location permission was denied. Choose a city to search.'),
    ).toBeTruthy();
    const location = screen.getByRole('combobox', { name: 'Location' });
    expect(document.activeElement).toBe(location);
    expect(search).not.toHaveBeenCalled();

    await user.selectOptions(location, 'Bengaluru');
    await user.selectOptions(screen.getByRole('combobox', { name: 'Distance' }), '5000');
    await user.click(await screen.findByRole('button', { name: 'Tennis' }));
    await user.click(screen.getByRole('button', { name: 'Search venues' }));

    const results = await screen.findByRole('list', { name: 'Nearby venues' });
    expect(within(results).getByText('750 m away')).toBeTruthy();
    expect(screen.getByText(/Narrow your search/)).toBeTruthy();
    expect(search).toHaveBeenCalledTimes(1);
    const [request] = search.mock.calls[0];
    expect(Object.fromEntries(request.searchParams)).toEqual({
      latitude: '12.9716',
      longitude: '77.5946',
      radiusMeters: '5000',
      sportId: tennisId,
    });

    const pin = await screen.findByRole('button', { name: 'Map pin for Lakeside Courts' });
    const locateVenue = within(results).getByRole('button', {
      name: 'Show Lakeside Courts on map',
    });
    expect(pin.getAttribute('aria-pressed')).toBe('false');
    await user.click(locateVenue);
    expect(pin.getAttribute('aria-pressed')).toBe('true');
    await user.click(screen.getByRole('button', { name: 'Map pin for City Courts' }));
    expect(locateVenue.getAttribute('aria-pressed')).toBe('false');
    expect(
      within(results)
        .getByRole('button', { name: 'Show City Courts on map' })
        .getAttribute('aria-pressed'),
    ).toBe('true');

    await user.click(
      within(results).getByRole('link', { name: 'View details for Lakeside Courts' }),
    );
    expect(await screen.findByRole('heading', { name: 'Lakeside Courts' })).toBeTruthy();
    expect(screen.getByRole('heading', { name: 'Centre Court' })).toBeTruthy();
    await user.click(screen.getByRole('link', { name: 'Back to discovery' }));
    expect(
      screen.getByRole('button', { name: 'Show City Courts on map' }).getAttribute('aria-pressed'),
    ).toBe('true');
    expect(search).toHaveBeenCalledTimes(1);
  });

  it('shows loading, offers a retry after failure, and clears the error for empty results', async () => {
    let complete!: (response: Response) => void;
    const pending = new Promise<Response>((resolve) => {
      complete = resolve;
    });
    const search = vi
      .fn<(request: URL) => Response | Promise<Response>>()
      .mockReturnValueOnce(pending)
      .mockReturnValueOnce(Response.json({ items: [], hasMore: false }));
    mockApi(search);
    const user = renderApp();

    await user.click(screen.getByRole('button', { name: 'Search venues' }));
    expect(screen.getByText('Choose a city to search.')).toBeTruthy();
    expect(search).not.toHaveBeenCalled();
    await screen.findByRole('button', { name: 'Tennis' });
    await user.selectOptions(screen.getByRole('combobox', { name: 'Location' }), 'Mumbai');
    await user.click(screen.getByRole('button', { name: 'Search venues' }));
    expect(screen.getByText('Searching nearby venues…')).toBeTruthy();
    complete(Response.json({ detail: 'Fixture unavailable' }, { status: 503 }));

    const error = await screen.findByRole('alert');
    expect(within(error).getByText(/Venue search is unavailable/)).toBeTruthy();
    await user.click(within(error).getByRole('button', { name: 'Retry' }));
    expect(
      await screen.findByText('No venues found. Try another sport, city or distance.'),
    ).toBeTruthy();
    expect(screen.queryByRole('alert')).toBeNull();
    expect(screen.queryByRole('region', { name: 'Venue map' })).toBeNull();
    expect(search).toHaveBeenCalledTimes(2);
    expect(search.mock.calls[1][0].searchParams.has('sportId')).toBe(false);
  });
});

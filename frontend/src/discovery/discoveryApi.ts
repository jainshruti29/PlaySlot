import { apiClient } from '../api/client';

export interface Coordinates {
  latitude: number;
  longitude: number;
}

export interface DiscoverySearch extends Coordinates {
  radiusMeters: number;
  sportId: string;
}

interface Sport {
  id: string;
  name: string;
}

interface Venue {
  venueId: string;
  name: string;
  distanceMeters: number;
  indicativePricePaise: number | null;
}

function record(value: unknown): Record<string, unknown> {
  if (typeof value !== 'object' || value === null || Array.isArray(value)) {
    throw new Error('Expected an object.');
  }
  return value as Record<string, unknown>;
}

function text(value: unknown): string {
  if (typeof value !== 'string' || !value.trim()) throw new Error('Expected text.');
  return value;
}

function number(value: unknown): number {
  if (typeof value !== 'number' || !Number.isSafeInteger(value) || value < 0) {
    throw new Error('Expected a non-negative integer.');
  }
  return value;
}

export function fetchSports(signal?: AbortSignal) {
  return apiClient.request('/discovery/sports', {
    signal,
    decode(value): Sport[] {
      if (!Array.isArray(value)) throw new Error('Expected sports.');
      return value.map((item: unknown) => {
        const sport = record(item);
        return { id: text(sport.id), name: text(sport.name) };
      });
    },
  });
}

export function searchVenues(search: DiscoverySearch, signal?: AbortSignal) {
  return apiClient.request('/discovery/venues', {
    query: { ...search, sportId: search.sportId || undefined },
    signal,
    timeoutMs: 10000,
    decode(value): { items: Venue[]; hasMore: boolean } {
      const page = record(value);
      if (!Array.isArray(page.items) || typeof page.hasMore !== 'boolean') {
        throw new Error('Expected venue results.');
      }
      return {
        items: page.items.map((item: unknown) => {
          const venue = record(item);
          return {
            venueId: text(venue.venueId),
            name: text(venue.name),
            distanceMeters: number(venue.distanceMeters),
            indicativePricePaise:
              venue.indicativePricePaise === null ? null : number(venue.indicativePricePaise),
          };
        }),
        hasMore: page.hasMore,
      };
    },
  });
}

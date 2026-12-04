import { apiClient } from '../api/client';
import { resolveApiUrls } from '../api/config';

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

export interface Venue extends Coordinates {
  venueId: string;
  name: string;
  distanceMeters: number;
  indicativePricePaise: number | null;
}

export const venueIdPattern = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i;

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

function coordinate(value: unknown, limit: number): number {
  if (typeof value !== 'number' || !Number.isFinite(value) || Math.abs(value) > limit) {
    throw new Error('Expected a valid coordinate.');
  }
  return value;
}

function list<T>(value: unknown, decode: (item: unknown) => T): T[] {
  if (!Array.isArray(value)) throw new Error('Expected a list.');
  return value.map(decode);
}

function uuid(value: unknown): string {
  const id = text(value);
  if (!venueIdPattern.test(id)) throw new Error('Expected a UUID.');
  return id;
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
            venueId: uuid(venue.venueId),
            name: text(venue.name),
            distanceMeters: number(venue.distanceMeters),
            latitude: coordinate(venue.latitude, 90),
            longitude: coordinate(venue.longitude, 180),
            indicativePricePaise:
              venue.indicativePricePaise === null ? null : number(venue.indicativePricePaise),
          };
        }),
        hasMore: page.hasMore,
      };
    },
  });
}

export function publicPhotoUrl(venueId: string, mediaId: string) {
  const { apiBaseUrl } = resolveApiUrls(import.meta.env);
  return `${apiBaseUrl}/venues/${uuid(venueId)}/media/${uuid(mediaId)}`;
}

export function fetchVenueDetails(venueId: string, signal?: AbortSignal) {
  return apiClient.request(`/venues/${uuid(venueId)}`, {
    signal,
    timeoutMs: 10000,
    decode(value) {
      const venue = record(value);
      const address = record(venue.address);
      return {
        name: text(venue.name),
        venueTimeZone: timeZone(venue.venueTimeZone),
        address: [
          address.line1,
          address.line2,
          address.locality,
          address.region,
          address.postalCode,
        ]
          .filter((part): part is string => typeof part === 'string' && Boolean(part.trim()))
          .join(', '),
        indicativePricePaise:
          venue.indicativePricePaise === null ? null : number(venue.indicativePricePaise),
        amenities: list(venue.amenities, text),
        media: list(venue.media, (item) => {
          const photo = record(item);
          return { mediaId: uuid(photo.mediaId), altText: text(photo.altText) };
        }),
        courts: list(venue.courts, (item) => {
          const court = record(item);
          if (court.indoor !== null && typeof court.indoor !== 'boolean') {
            throw new Error('Expected an indoor/outdoor attribute.');
          }
          return {
            courtId: uuid(court.courtId),
            name: text(court.name),
            resourceType: text(court.resourceType),
            surface: court.surface === null ? null : text(court.surface),
            capacity: court.capacity === null ? null : number(court.capacity),
            indoor: court.indoor,
            sports: list(court.sports, text),
          };
        }),
      };
    },
  });
}

function timeZone(value: unknown): string {
  const id = text(value);
  new Intl.DateTimeFormat('en-IN', { timeZone: id });
  return id;
}

function instant(value: unknown): string {
  const timestamp = text(value);
  if (!timestamp.endsWith('Z') || !Number.isFinite(Date.parse(timestamp))) {
    throw new Error('Expected a UTC timestamp.');
  }
  return timestamp;
}

export interface AvailableSlot {
  slotId: string;
  startsAt: string;
  endsAt: string;
  durationMinutes: number;
  pricePaise: number | null;
  available: boolean;
}

export function fetchVenueAvailability(
  venueId: string,
  date: string,
  sportId: string,
  signal?: AbortSignal,
) {
  return apiClient.request(`/venues/${uuid(venueId)}/availability`, {
    query: { date, sportId: uuid(sportId) },
    signal,
    timeoutMs: 10000,
    decode(value) {
      const response = record(value);
      return list(response.courts, (item) => {
        const court = record(item);
        return {
          courtId: uuid(court.courtId),
          slots: list(court.slots, (item): AvailableSlot => {
            const slot = record(item);
            const startsAt = instant(slot.startsAt);
            const endsAt = instant(slot.endsAt);
            const durationMinutes = number(slot.durationMinutes);
            if (
              Date.parse(endsAt) - Date.parse(startsAt) !== durationMinutes * 60000 ||
              ![15, 30, 60].includes(durationMinutes)
            ) {
              throw new Error('Expected a supported slot duration.');
            }
            return {
              slotId: uuid(slot.slotId),
              startsAt,
              endsAt,
              durationMinutes,
              pricePaise: slot.pricePaise === null ? null : number(slot.pricePaise),
              available:
                slot.available === true &&
                slot.status === 'AVAILABLE' &&
                list(slot.sportIds, uuid).includes(sportId),
            };
          }),
        };
      });
    },
  });
}

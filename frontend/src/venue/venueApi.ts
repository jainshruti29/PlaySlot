import { apiClient } from '../api/client';
import { session } from '../auth/session';

export interface Summary {
  venueId: string;
  name: string;
  publicationState: string;
  approvalState: string;
}
export interface Address {
  line1: string;
  line2?: string;
  locality: string;
  region: string;
  postalCode: string;
  countryCode: string;
}
export interface Photo {
  mediaId: string;
  url: string;
  altText: string;
}
export interface Venue extends Summary {
  address: Address;
  latitude: number;
  longitude: number;
  venueTimeZone: string;
  amenities: string[];
  media: Photo[];
  version: number;
}
export interface Court {
  courtId: string;
  name: string;
  sportIds: string[];
  status: string;
  version: number;
  resourceType: string;
  capacity: number | null;
  surface: string | null;
  indoor: boolean | null;
}
export interface Options {
  sports: { id: string; name: string }[];
  amenities: string[];
}
export interface Interval {
  startMinute: number;
  endMinute: number;
}
export interface CalendarDay {
  date: string;
  timeZone: string;
  exception: boolean;
  hours: Interval[];
  closures: {
    id: string;
    startsAt: string;
    endsAt: string;
    reason: string;
    courtId: string | null;
  }[];
}

export interface OwnerDashboard {
  timeZone: string;
  fromDate: string;
  untilDateExclusive: string;
  asOf: string;
  currency: 'INR';
  bookedSlots: number;
  bookableSlots: number;
  grossBookingValuePaise: string;
  courts: {
    courtId: string;
    name: string;
    reservations: number;
    bookedSlots: number;
    bookableSlots: number;
    grossBookingValuePaise: string;
  }[];
  upcoming: {
    bookingId: string;
    courtName: string;
    startsAt: string;
    endsAt: string;
    channel: 'CUSTOMER' | 'WALK_IN';
  }[];
}

export interface OwnerCalendar {
  date: string;
  days: number;
  timeZone: string;
  courts: {
    courtId: string;
    name: string;
    sessions: {
      slotId: string;
      date: string;
      startsAt: string;
      endsAt: string;
      status: 'AVAILABLE' | 'HELD' | 'BOOKED' | 'BLOCKED';
      canBlock: boolean;
    }[];
  }[];
  blocks: {
    id: string;
    courtId: string | null;
    startsAt: string;
    endsAt: string;
    reason: string;
  }[];
}

export interface VenueReviewHistory {
  items: {
    id: number;
    actorId: string;
    action: string;
    reasonCode: string | null;
    previousState: string | null;
    resultingState: string | null;
    resultingVersion: number | null;
    recordedAt: string;
  }[];
  nextBefore: number | null;
}

function object<T>(value: unknown): T {
  if (!value || typeof value !== 'object' || Array.isArray(value))
    throw new Error('Expected an object.');
  return value as T;
}
function array<T>(value: unknown): T[] {
  if (!Array.isArray(value)) throw new Error('Expected a list.');
  return value.map((item) => object<T>(item));
}
const empty = (value: unknown) => {
  if (value !== undefined) throw new Error('Expected an empty response.');
};
type Method = 'POST' | 'PATCH' | 'PUT' | 'DELETE';

function get<T>(path: string, decode: (value: unknown) => T, signal?: AbortSignal, date?: string) {
  return session.authorized((token) =>
    apiClient.request(path, {
      headers: { Authorization: `Bearer ${token}` },
      decode,
      signal,
      query: { date },
      timeoutMs: 15_000,
    }),
  );
}

const pendingKeys = new Map<string, string>();
function write<T>(
  path: string,
  method: Method,
  body: unknown,
  decode: (value: unknown) => T,
  key?: string,
) {
  return session.authorized((token) =>
    apiClient.request(path, {
      method,
      body,
      decode,
      timeoutMs: 20_000,
      headers: { Authorization: `Bearer ${token}`, ...(key ? { 'Idempotency-Key': key } : {}) },
    }),
  );
}
async function command<T>(
  path: string,
  method: Method,
  body: unknown,
  decode: (value: unknown) => T,
) {
  const fingerprint = JSON.stringify([
    session.getSnapshot().profile?.accountId,
    path,
    method,
    body,
  ]);
  const key = pendingKeys.get(fingerprint) ?? crypto.randomUUID();
  pendingKeys.set(fingerprint, key);
  if (pendingKeys.size > 50) pendingKeys.delete(pendingKeys.keys().next().value!);
  const result = await write(path, method, body, decode, key);
  pendingKeys.delete(fingerprint);
  return result;
}

const partner = (id: string) => `/partner/venues/${id}`;
const venue = (id: string) => `/venues/${id}`;

export const venueApi = {
  venues: (signal?: AbortSignal) => get('/partner/venues', array<Summary>, signal),
  options: (signal?: AbortSignal) => get('/partner/venue-options', object<Options>, signal),
  onboarding: (signal?: AbortSignal) =>
    get('/partner/onboarding', object<{ status: string }>, signal),
  apply: () => write('/partner/onboarding', 'POST', undefined, object<{ status: string }>),
  venue: (id: string, signal?: AbortSignal) => get(partner(id), object<Venue>, signal),
  adminVenue: (id: string, signal?: AbortSignal) =>
    get('/admin/venues/' + id, object<Venue>, signal),
  venueDecision: (id: string, body: unknown) =>
    command('/admin/venues/' + id + '/decisions', 'POST', body, object<Venue>),
  reviewHistory: (id: string, before: number | undefined, signal: AbortSignal) =>
    session.authorized((token) =>
      apiClient.request('/admin/venues/' + id + '/review-history', {
        headers: { Authorization: `Bearer ${token}` },
        query: { before },
        signal,
        decode: object<VenueReviewHistory>,
      }),
    ),
  dashboard: (id: string, signal?: AbortSignal) =>
    get(partner(id) + '/dashboard', object<OwnerDashboard>, signal),
  calendar: (id: string, date: string, days: number, signal?: AbortSignal) =>
    session.authorized((token) =>
      apiClient.request(partner(id) + '/calendar', {
        headers: { Authorization: `Bearer ${token}` },
        query: { date, days },
        signal,
        decode: object<OwnerCalendar>,
      }),
    ),
  create: (body: unknown) => command('/venues', 'POST', body, object<Venue>),
  update: (id: string, body: unknown) => command(venue(id), 'PATCH', body, object<Venue>),
  lifecycle: (id: string, body: unknown) =>
    command(partner(id) + '/lifecycle', 'POST', body, object<Venue>),
  courts: (id: string, signal?: AbortSignal) => get(partner(id) + '/courts', array<Court>, signal),
  saveCourt: (id: string, courtId: string | undefined, body: unknown) =>
    command(
      venue(id) + '/courts' + (courtId ? '/' + courtId : ''),
      courtId ? 'PATCH' : 'POST',
      body,
      object<Court>,
    ),
  upload: (id: string, body: FormData, key: string) =>
    write(partner(id) + '/media', 'POST', body, object<Photo>, key),
  photo: (venueId: string, mediaId: string, signal: AbortSignal) =>
    session.authorized((token) =>
      apiClient.request(partner(venueId) + '/media/' + mediaId, {
        headers: { Authorization: `Bearer ${token}` },
        responseType: 'blob',
        signal,
        timeoutMs: 15_000,
        decode: (value) => {
          if (!(value instanceof Blob)) throw new Error('Expected an image.');
          return value;
        },
      }),
    ),
  day: (id: string, date: string, signal?: AbortSignal) =>
    get(partner(id) + '/hours', object<CalendarDay>, signal, date),
  weekly: (id: string, body: unknown) =>
    write(partner(id) + '/hours', 'POST', body, object<{ revision: number }>),
  exception: (id: string, date: string, body: unknown) =>
    write(partner(id) + '/hours/exceptions/' + date, 'PUT', body, empty),
  zone: (id: string, timeZone: string) =>
    write(partner(id) + '/time-zone', 'PUT', { timeZone }, empty),
  closure: (id: string, body: unknown) =>
    write(partner(id) + '/closures', 'POST', body, object<{ id: string }>),
  cancelClosure: (id: string, closure: string) =>
    write(partner(id) + '/closures/' + closure, 'DELETE', undefined, empty),
};

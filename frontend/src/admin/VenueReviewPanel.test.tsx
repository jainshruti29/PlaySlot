// @vitest-environment jsdom
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { venueApi, type Venue } from '../venue/venueApi';
import VenueReviewPanel from './VenueReviewPanel';

vi.mock('../venue/venueApi', () => ({
  venueApi: { adminVenue: vi.fn(), reviewHistory: vi.fn(), venueDecision: vi.fn() },
}));

afterEach(cleanup);

it('submits the reviewed version and reason and refreshes audit history', async () => {
  const venue: Venue = {
    venueId: 'venue-a',
    name: 'Centre Courts',
    address: {
      line1: '1 Court Road',
      locality: 'Pune',
      region: 'Maharashtra',
      postalCode: '411001',
      countryCode: 'IN',
    },
    latitude: 18,
    longitude: 73,
    venueTimeZone: 'Asia/Kolkata',
    amenities: [],
    media: [],
    version: 5,
    approvalState: 'IN_REVIEW',
    publicationState: 'DRAFT',
  };
  vi.mocked(venueApi.adminVenue).mockResolvedValue(venue);
  vi.mocked(venueApi.venueDecision).mockResolvedValue({
    ...venue,
    version: 6,
    approvalState: 'APPROVED',
  });
  vi.mocked(venueApi.reviewHistory)
    .mockResolvedValueOnce({ items: [], nextBefore: null })
    .mockResolvedValue({
      items: [
        {
          id: 1,
          action: 'VENUE_APPROVED',
          reasonCode: 'PROFILE_CHECKED',
          actorId: 'reviewer-a',
          previousState: 'IN_REVIEW',
          resultingState: 'APPROVED',
          resultingVersion: 6,
          recordedAt: '2026-12-06T11:30:00Z',
        },
      ],
      nextBefore: null,
    });
  render(
    <QueryClientProvider client={new QueryClient()}>
      <VenueReviewPanel venueId="venue-a" actor="reviewer-a" close={vi.fn()} />
    </QueryClientProvider>,
  );
  await screen.findByText('No review decisions recorded.');
  fireEvent.change(screen.getByRole('textbox', { name: 'Reason code' }), {
    target: { value: 'profile_checked' },
  });
  fireEvent.click(screen.getByRole('button', { name: 'Approve venue' }));
  expect(await screen.findByText(/PROFILE_CHECKED.*reviewer-a/)).toBeTruthy();
  expect(venueApi.venueDecision).toHaveBeenCalledWith('venue-a', {
    action: 'APPROVE',
    expectedVersion: 5,
    reasonCode: 'PROFILE_CHECKED',
  });
  expect(screen.getByRole('button', { name: 'Suspend venue' })).toBeTruthy();
});

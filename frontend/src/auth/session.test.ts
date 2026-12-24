import { afterEach, describe, expect, it, vi } from 'vitest';
import { createSession } from './session';
import { ApiError } from '../api/client';

function fixture() {
  const pair = { accessToken: 'access', refreshToken: 'refresh', expiresIn: 600 };
  const successor = { ...pair, accessToken: 'next-access', refreshToken: 'next-refresh' };
  const profile = {
    accountId: 'owner',
    email: 'owner@example.test',
    displayName: null,
    emailVerified: false,
    platformRoles: ['CUSTOMER'],
  };
  const api = {
    login: vi.fn(async () => pair),
    refresh: vi.fn(async () => successor),
    logout: vi.fn(async () => undefined),
    me: vi.fn(async () => profile),
  };
  return { api, profile, successor, session: createSession(api) };
}

afterEach(() => {
  vi.useRealTimers();
});

describe('in-memory authentication session', () => {
  it('reloads live roles with the existing session and preserves it on a network failure', async () => {
    const { api, profile, session } = fixture();
    await session.login('owner@example.test', 'password');
    const approved = { ...profile, platformRoles: ['CUSTOMER', 'PARTNER'] };
    api.me.mockRejectedValueOnce(new Error('Connection lost')).mockResolvedValueOnce(approved);

    await expect(session.reloadProfile()).rejects.toThrow('Connection lost');
    expect(session.getSnapshot().profile).toEqual(profile);
    await session.reloadProfile();

    expect(api.me).toHaveBeenLastCalledWith('access');
    expect(api.refresh).not.toHaveBeenCalled();
    expect(session.getSnapshot().profile).toEqual(approved);
    await session.logout();
  });

  it('refreshes a rejected bearer token and retries the authorized request once', async () => {
    const { session, api } = fixture();
    await session.login('owner@example.test', 'password');
    const request = vi
      .fn<(token: string) => Promise<string>>()
      .mockRejectedValueOnce(
        new ApiError({
          kind: 'http',
          status: 401,
          code: 'INVALID_ACCESS_TOKEN',
          message: 'Expired',
        }),
      )
      .mockResolvedValueOnce('venue');
    await expect(session.authorized(request)).resolves.toBe('venue');
    expect(api.refresh).toHaveBeenCalledExactlyOnceWith('refresh');
    expect(request.mock.calls).toEqual([['access'], ['next-access']]);
    await session.logout();
  });
  it('loads the authenticated profile and rotates the timer-managed session once', async () => {
    vi.useFakeTimers();
    const { api, session, profile } = fixture();
    await session.login('owner@example.test', 'password');
    expect(session.getSnapshot()).toEqual({ profile, notice: null });
    await vi.advanceTimersByTimeAsync(570_000);
    expect(api.refresh).toHaveBeenCalledExactlyOnceWith('refresh');
    expect(api.me).toHaveBeenLastCalledWith('next-access');
    await session.logout();
    expect(api.logout).toHaveBeenCalledExactlyOnceWith('next-refresh');
    expect(session.getSnapshot().profile).toBeNull();
  });

  it('deduplicates refresh and never restores a logged-out session', async () => {
    const { api, successor, session } = fixture();
    let finish!: (value: typeof successor) => void;
    api.refresh.mockReturnValueOnce(
      new Promise((resolve) => {
        finish = resolve;
      }),
    );
    await session.login('owner@example.test', 'password');
    const refreshing = session.refresh();
    expect(session.refresh()).toBe(refreshing);
    await session.logout();
    finish(successor);
    await refreshing;
    expect(api.refresh).toHaveBeenCalledTimes(1);
    expect(api.logout).toHaveBeenCalledExactlyOnceWith('refresh');
    expect(session.getSnapshot().profile).toBeNull();
  });

  it('clears the session and requires sign-in after a failed rotation', async () => {
    const { api, session } = fixture();
    await session.login('owner@example.test', 'password');
    api.refresh.mockRejectedValueOnce(new Error('Unavailable'));
    await session.refresh();
    expect(session.getSnapshot()).toEqual({
      profile: null,
      notice: 'Your session ended. Sign in again to continue.',
    });
  });

  it('clears locally if the server cannot confirm logout', async () => {
    const { api, session } = fixture();
    await session.login('owner@example.test', 'password');
    api.logout.mockRejectedValueOnce(new Error('Unavailable'));
    await session.logout();
    expect(session.getSnapshot()).toEqual({
      profile: null,
      notice: 'Signed out here. Server sign-out could not be confirmed.',
    });
  });
});

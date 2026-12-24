import { useSyncExternalStore } from 'react';
import { authApi } from './authApi';
import { ApiError } from '../api/client';
import type { Profile, Tokens } from './authApi';

interface Session {
  profile: Profile | null;
  notice: string | null;
}

type SessionApi = Pick<typeof authApi, 'login' | 'refresh' | 'logout' | 'me'>;

export function createSession(api: SessionApi) {
  let snapshot: Session = { profile: null, notice: null };
  let tokens: Tokens | null = null;
  let version = 0;
  let timer: ReturnType<typeof setTimeout> | undefined;
  let refreshing: Promise<void> | undefined;
  const listeners = new Set<() => void>();

  function publish(profile: Profile | null, notice: string | null = null) {
    snapshot = { profile, notice };
    listeners.forEach((listener) => listener());
  }

  function clear(notice: string | null = null) {
    version++;
    tokens = null;
    refreshing = undefined;
    clearTimeout(timer);
    publish(null, notice);
  }

  function replaceTokens(pair: Tokens) {
    tokens = pair;
    clearTimeout(timer);
    timer = setTimeout(() => void refresh(), Math.max(1, pair.expiresIn - 30) * 1000);
  }

  function refresh() {
    if (refreshing) return refreshing;
    if (!tokens) return Promise.resolve();
    const currentVersion = version;
    const currentToken = tokens.refreshToken;
    refreshing = (async () => {
      try {
        const pair = await api.refresh(currentToken);
        if (currentVersion !== version) return;
        // Retain the successor before checking the account so concurrent logout can revoke it.
        replaceTokens(pair);
        const profile = await api.me(pair.accessToken);
        if (currentVersion === version) publish(profile);
      } catch {
        if (currentVersion === version) clear('Your session ended. Sign in again to continue.');
      } finally {
        if (currentVersion === version) refreshing = undefined;
      }
    })();
    return refreshing;
  }

  const session = {
    subscribe(listener: () => void) {
      listeners.add(listener);
      return () => listeners.delete(listener);
    },
    getSnapshot: () => snapshot,
    async authorized<T>(request: (token: string) => Promise<T>): Promise<T> {
      const attempt = version;
      const access = tokens?.accessToken;
      if (!access)
        throw new ApiError({
          kind: 'http',
          status: 401,
          code: 'INVALID_ACCESS_TOKEN',
          message: 'Sign in to continue.',
        });
      try {
        return await request(access);
      } catch (error) {
        if (!(error instanceof ApiError) || error.status !== 401 || attempt !== version)
          throw error;
        if (tokens?.accessToken === access) await refresh();
        if (attempt !== version || !tokens) throw error;
        return request(tokens.accessToken);
      }
    },
    async login(email: string, password: string) {
      const attempt = ++version;
      const pair = await api.login(email, password);
      try {
        const profile = await api.me(pair.accessToken);
        if (attempt === version) {
          replaceTokens(pair);
          publish(profile);
          return;
        }
      } catch (error) {
        void api.logout(pair.refreshToken).catch(() => {});
        throw error;
      }
      void api.logout(pair.refreshToken).catch(() => {});
    },
    refresh,
    async reloadProfile(): Promise<Profile | undefined> {
      const attempt = version;
      const profile = await session.authorized(api.me);
      if (attempt !== version) return undefined;
      publish(profile);
      return profile;
    },
    async logout() {
      const previous = tokens;
      clear();
      if (!previous) return;
      const attempt = version;
      try {
        await api.logout(previous.refreshToken);
      } catch {
        if (attempt === version)
          publish(null, 'Signed out here. Server sign-out could not be confirmed.');
      }
    },
  };
  return session;
}

export const session = createSession(authApi);

export function useSession() {
  return useSyncExternalStore(session.subscribe, session.getSnapshot);
}

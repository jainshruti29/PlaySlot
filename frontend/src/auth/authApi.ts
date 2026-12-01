import { apiClient } from '../api/client';

export interface Tokens {
  accessToken: string;
  refreshToken: string;
  expiresIn: number;
}

export interface Profile {
  accountId: string;
  email: string;
  displayName: string | null;
  emailVerified: boolean;
  platformRoles: string[];
}

type Challenge = 'password-reset' | 'email-verification';

function record(value: unknown): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value))
    throw new Error('Expected object.');
  return value as Record<string, unknown>;
}

function tokens(value: unknown): Tokens {
  const { accessToken, refreshToken, expiresIn, tokenType } = record(value);
  if (
    typeof accessToken !== 'string' ||
    !accessToken ||
    typeof refreshToken !== 'string' ||
    !refreshToken ||
    typeof expiresIn !== 'number' ||
    !Number.isSafeInteger(expiresIn) ||
    expiresIn <= 0 ||
    expiresIn > 600 ||
    tokenType !== 'Bearer'
  )
    throw new Error('Invalid token response.');
  return { accessToken, refreshToken, expiresIn };
}

function profile(value: unknown): Profile {
  const { accountId, email, displayName, emailVerified, platformRoles } = record(value);
  if (
    typeof accountId !== 'string' ||
    typeof email !== 'string' ||
    (displayName !== null && typeof displayName !== 'string') ||
    typeof emailVerified !== 'boolean' ||
    !Array.isArray(platformRoles) ||
    !platformRoles.every((role): role is string => typeof role === 'string')
  ) {
    throw new Error('Invalid profile.');
  }
  return { accountId, email, displayName, emailVerified, platformRoles };
}

const empty = (value: unknown) => {
  if (value !== undefined) throw new Error('Expected an empty response.');
};

export const authApi = {
  login: (email: string, password: string) =>
    apiClient.request('/auth/login', {
      method: 'POST',
      timeoutMs: 15_000,
      body: { email, password },
      decode: tokens,
    }),
  refresh: (refreshToken: string) =>
    apiClient.request('/auth/refresh', {
      method: 'POST',
      timeoutMs: 15_000,
      body: { refreshToken },
      decode: tokens,
    }),
  logout: (refreshToken: string) =>
    apiClient.request('/auth/logout', {
      method: 'POST',
      timeoutMs: 15_000,
      body: { refreshToken },
      decode: empty,
    }),
  me: (accessToken: string) =>
    apiClient.request('/me', {
      timeoutMs: 15_000,
      headers: { Authorization: `Bearer ${accessToken}` },
      decode: profile,
    }),
  register: (email: string, password: string) =>
    apiClient.request('/auth/register', {
      method: 'POST',
      timeoutMs: 15_000,
      body: { email, password },
      decode: empty,
    }),
  requestCode: (flow: Challenge, email: string) =>
    apiClient.request(`/auth/${flow}/request`, {
      method: 'POST',
      timeoutMs: 15_000,
      body: { email },
      decode: empty,
    }),
  confirmCode: (flow: Challenge, token: string, password?: string) =>
    apiClient.request(`/auth/${flow}/confirm`, {
      method: 'POST',
      timeoutMs: 15_000,
      body: { token, password },
      decode: empty,
    }),
};

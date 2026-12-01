import { isCancelledError } from '@tanstack/react-query';
import { describe, expect, test, vi } from 'vitest';
import { ApiError, createApiClient } from './client';
import { resolveApiUrls } from './config';
import { backendHealthQuery, createQueryClient } from './query';

const urls = resolveApiUrls({});

function mockClient() {
  const fetcher = vi.fn<typeof fetch>();
  return { fetcher, client: createApiClient(urls, fetcher) };
}

function decodeString(value: unknown): string {
  if (typeof value !== 'string') throw new Error('Expected a string.');
  return value;
}

describe('API URLs', () => {
  test('supports same-origin defaults, an external API origin, and a health override', () => {
    expect(urls).toEqual({ apiBaseUrl: '/api/v1', healthUrl: '/actuator/health' });
    expect(resolveApiUrls({ VITE_API_BASE_URL: ' https://api.example.test/api/v1/ ' })).toEqual({
      apiBaseUrl: 'https://api.example.test/api/v1',
      healthUrl: 'https://api.example.test/actuator/health',
    });
    expect(
      resolveApiUrls({ VITE_API_BASE_URL: '/gateway/v1/', VITE_HEALTH_URL: '/ready' }),
    ).toEqual({
      apiBaseUrl: '/gateway/v1',
      healthUrl: '/ready',
    });
  });

  test.each([
    '//api.example.test/api',
    'ftp://api.example.test/api',
    '/',
    '/api?key=value',
    'https://name:password@api.example.test/api',
  ])('rejects an invalid API configuration', (apiBaseUrl) => {
    expect(() => resolveApiUrls({ VITE_API_BASE_URL: apiBaseUrl })).toThrow('API URLs must');
  });
});

describe('API client', () => {
  test('encodes query parameters and sends typed JSON with caller headers', async () => {
    const { client, fetcher } = mockClient();
    fetcher.mockResolvedValueOnce(Response.json('created', { status: 201 }));

    const response = await client.request<string, { quoteId: string }>('/bookings', {
      method: 'POST',
      body: { quoteId: 'quote' },
      headers: { 'Idempotency-Key': 'booking-key' },
      query: { cursor: 'next +', limit: 20, omitted: undefined },
      decode: decodeString,
    });

    expect(response).toBe('created');
    const [url, request] = fetcher.mock.calls[0];
    expect(url).toBe('/api/v1/bookings?cursor=next+%2B&limit=20');
    expect(request?.method).toBe('POST');
    expect(request?.credentials).toBe('omit');
    expect(request?.body).toBe('{"quoteId":"quote"}');
    const headers = new Headers(request?.headers);
    expect(headers.get('Accept')).toBe('application/json, application/problem+json');
    expect(headers.get('Content-Type')).toBe('application/json');
    expect(headers.get('Idempotency-Key')).toBe('booking-key');
  });

  test('normalizes ProblemDetail with the HTTP status and redacted field violations', async () => {
    const { client, fetcher } = mockClient();
    fetcher.mockResolvedValueOnce(
      Response.json(
        {
          status: 500,
          code: 'SLOT_UNAVAILABLE',
          detail: 'The requested slot is unavailable.',
          traceId: 'body-id',
          violations: [{ field: 'slotId', rule: 'Valid', rejectedValue: 'hidden' }, null],
        },
        {
          status: 409,
          headers: { 'Content-Type': 'application/problem+json', 'X-Correlation-ID': 'header-id' },
        },
      ),
    );

    await expect(client.request('/bookings', { decode: decodeString })).rejects.toMatchObject({
      name: 'ApiError',
      kind: 'http',
      code: 'SLOT_UNAVAILABLE',
      status: 409,
      message: 'The requested slot is unavailable.',
      correlationId: 'header-id',
      violations: [{ field: 'slotId', rule: 'Valid' }],
    });
  });

  test('uses the body trace ID and falls back safely for non-JSON errors', async () => {
    const { client, fetcher } = mockClient();
    fetcher
      .mockResolvedValueOnce(
        Response.json({ traceId: 'server-trace', code: 'FORBIDDEN' }, { status: 403 }),
      )
      .mockResolvedValueOnce(new Response('<html>internal proxy details</html>', { status: 502 }));

    await expect(client.health()).rejects.toMatchObject({
      code: 'FORBIDDEN',
      correlationId: 'server-trace',
    });
    await expect(client.health()).rejects.toMatchObject({
      kind: 'http',
      status: 502,
      code: 'HTTP_ERROR',
      message: 'PlaySlot returned HTTP 502.',
    });
  });

  test('rejects unreadable JSON and responses that fail their decoder', async () => {
    const { client, fetcher } = mockClient();
    fetcher
      .mockResolvedValueOnce(
        new Response('invalid json', { headers: { 'X-Correlation-ID': 'bad-json' } }),
      )
      .mockResolvedValueOnce(Response.json({ status: 42 }));

    await expect(client.health()).rejects.toMatchObject({
      kind: 'invalid-response',
      status: 200,
      code: 'INVALID_RESPONSE',
      correlationId: 'bad-json',
    });
    await expect(client.health()).rejects.toMatchObject({
      kind: 'invalid-response',
      code: 'INVALID_RESPONSE',
    });
  });

  test('handles empty success responses and sanitizes network errors', async () => {
    const { client, fetcher } = mockClient();
    const decodeEmpty = vi.fn((value: unknown) => value);
    fetcher
      .mockResolvedValueOnce(new Response(null, { status: 204 }))
      .mockResolvedValueOnce(new Response(null, { status: 202 }))
      .mockRejectedValueOnce(new TypeError('private network details'));

    await expect(
      client.request('/example', { method: 'DELETE', decode: decodeEmpty }),
    ).resolves.toBeUndefined();
    expect(decodeEmpty).toHaveBeenCalledWith(undefined);
    await expect(
      client.request('/example', { method: 'POST', decode: decodeEmpty }),
    ).resolves.toBeUndefined();
    await expect(client.health()).rejects.toMatchObject({
      kind: 'network',
      code: 'NETWORK_ERROR',
      message: 'Unable to reach PlaySlot.',
    });
  });

  test('preserves a cancellation signal before or during fetch', async () => {
    const { client, fetcher } = mockClient();
    const before = new AbortController();
    before.abort();

    await expect(client.health(before.signal)).rejects.toMatchObject({ name: 'AbortError' });
    expect(fetcher).not.toHaveBeenCalled();

    const during = new AbortController();
    fetcher.mockImplementationOnce(
      (_url, options) =>
        new Promise((_resolve, reject) => {
          options?.signal?.addEventListener('abort', () => reject(options.signal?.reason), {
            once: true,
          });
        }),
    );

    const health = client.health(during.signal);
    expect(fetcher.mock.calls[0][1]?.signal).toBe(during.signal);
    during.abort();
    await expect(health).rejects.toMatchObject({ name: 'AbortError' });
  });

  test('rejects paths outside of the configured API base without fetching', () => {
    const { client, fetcher } = mockClient();
    expect(() =>
      client.request('//another.example.test/bookings', { decode: decodeString }),
    ).toThrow('API-relative path');
    expect(() => client.request('/%2e%2e/bookings', { decode: decodeString })).toThrow(
      'API-relative path',
    );
    expect(fetcher).not.toHaveBeenCalled();
  });
});

describe('TanStack Query integration', () => {
  test('uses a typed health result and caches fresh responses', async () => {
    const { client, fetcher } = mockClient();
    fetcher.mockResolvedValueOnce(
      Response.json({ status: 'UP', details: { database: 'available' } }),
    );
    const queryClient = createQueryClient();
    try {
      await expect(queryClient.fetchQuery(backendHealthQuery(client))).resolves.toEqual({
        status: 'UP',
      });
      await expect(queryClient.fetchQuery(backendHealthQuery(client))).resolves.toEqual({
        status: 'UP',
      });
      expect(fetcher).toHaveBeenCalledTimes(1);
      expect(fetcher.mock.calls[0][0]).toBe('/actuator/health');
    } finally {
      queryClient.clear();
    }
  });

  test('passes TanStack Query cancellation to fetch', async () => {
    const { client, fetcher } = mockClient();
    fetcher.mockImplementationOnce(
      (_url, options) =>
        new Promise((_resolve, reject) => {
          options?.signal?.addEventListener('abort', () => reject(options.signal?.reason), {
            once: true,
          });
        }),
    );
    const queryClient = createQueryClient();
    const options = backendHealthQuery(client);
    try {
      const outcome = queryClient.fetchQuery(options).catch((error: unknown) => error);
      const signal = fetcher.mock.calls[0][1]?.signal;
      expect(signal?.aborted).toBe(false);
      await queryClient.cancelQueries({ queryKey: options.queryKey });
      expect(signal?.aborted).toBe(true);
      expect(isCancelledError(await outcome)).toBe(true);
    } finally {
      queryClient.clear();
    }
  });

  test('retries a temporary server failure but never retries authorization errors', async () => {
    const { client, fetcher } = mockClient();
    fetcher
      .mockResolvedValueOnce(Response.json({ status: 'DOWN' }, { status: 503 }))
      .mockResolvedValueOnce(Response.json({ status: 'UP' }))
      .mockResolvedValueOnce(Response.json({ code: 'INVALID_ACCESS_TOKEN' }, { status: 401 }));
    const queryClient = createQueryClient();
    const options = { ...backendHealthQuery(client), retryDelay: 0 };
    try {
      await expect(queryClient.fetchQuery(options)).resolves.toEqual({ status: 'UP' });
      expect(fetcher).toHaveBeenCalledTimes(2);
      queryClient.removeQueries({ queryKey: options.queryKey });
      await expect(queryClient.fetchQuery(options)).rejects.toBeInstanceOf(ApiError);
      expect(fetcher).toHaveBeenCalledTimes(3);
    } finally {
      queryClient.clear();
    }
  });
});

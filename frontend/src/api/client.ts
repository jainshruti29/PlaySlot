import { resolveApiUrls } from './config';
import type { ApiUrls } from './config';

type ErrorKind = 'http' | 'network' | 'invalid-response';

interface Violation {
  field: string;
  rule: string;
}

interface ApiErrorDetails {
  kind: ErrorKind;
  code: string;
  message: string;
  status?: number;
  correlationId?: string;
  violations?: Violation[];
}

export class ApiError extends Error {
  readonly kind: ErrorKind;
  readonly code: string;
  readonly status?: number;
  readonly correlationId?: string;
  readonly violations: readonly Violation[];

  constructor({ kind, code, message, status, correlationId, violations = [] }: ApiErrorDetails) {
    super(message);
    this.name = 'ApiError';
    this.kind = kind;
    this.code = code;
    this.status = status;
    this.correlationId = correlationId;
    this.violations = violations;
  }
}

interface RequestOptions<TResponse, TBody> {
  decode: (value: unknown) => TResponse;
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';
  body?: TBody;
  query?: Record<string, string | number | boolean | null | undefined>;
  headers?: HeadersInit;
  signal?: AbortSignal;
  timeoutMs?: number;
  responseType?: 'blob';
}

interface BackendHealth {
  status: string;
}

export function createApiClient(
  urls: ApiUrls,
  fetcher: typeof fetch = (...args) => globalThis.fetch(...args),
) {
  return {
    request<TResponse, TBody = never>(path: string, options: RequestOptions<TResponse, TBody>) {
      const hasTraversal = path
        .split('/')
        .some((part) => ['.', '..'].includes(part.replace(/%2e/gi, '.')));
      if (!/^\/(?!\/)[^?#\\]*$/.test(path) || hasTraversal) {
        throw new Error('Supply an API-relative path and pass query parameters separately.');
      }
      return execute(urls.apiBaseUrl + path, options, fetcher);
    },
    health(signal?: AbortSignal) {
      return execute(urls.healthUrl, { decode: decodeHealth, signal }, fetcher);
    },
  };
}

async function execute<TResponse, TBody>(
  url: string,
  {
    decode,
    method = 'GET',
    query,
    body,
    headers,
    signal,
    timeoutMs,
    responseType,
  }: RequestOptions<TResponse, TBody>,
  fetcher: typeof fetch,
): Promise<TResponse> {
  signal?.throwIfAborted();
  const params = new URLSearchParams();
  for (const [key, value] of Object.entries(query ?? {})) {
    if (value != null) params.set(key, String(value));
  }
  const target = params.size ? `${url}?${params}` : url;

  const requestHeaders = new Headers(headers);
  requestHeaders.set('Accept', 'application/json, application/problem+json');
  const requestBody =
    body instanceof FormData ? body : body === undefined ? undefined : JSON.stringify(body);
  const timeout = timeoutMs === undefined ? undefined : AbortSignal.timeout(timeoutMs);
  const requestSignal =
    signal && timeout ? AbortSignal.any([signal, timeout]) : (signal ?? timeout);
  if (requestBody !== undefined && !(body instanceof FormData))
    requestHeaders.set('Content-Type', 'application/json');

  let response: Response;
  try {
    response = await fetcher(target, {
      method,
      headers: requestHeaders,
      body: requestBody,
      signal: requestSignal,
      credentials: 'omit',
    });
  } catch (error) {
    throwIfCancelled(error, signal);
    throw new ApiError({
      kind: 'network',
      code: 'NETWORK_ERROR',
      message: 'Unable to reach PlaySlot.',
    });
  }

  const correlationId = response.headers.get('X-Correlation-ID') ?? undefined;
  let payload: unknown;
  try {
    if (response.ok && responseType === 'blob') {
      payload = await response.blob();
    } else if (response.status === 202 && response.ok) {
      const text = await response.text();
      if (text.trim()) payload = JSON.parse(text) as unknown;
    } else if (response.status !== 204 && response.status !== 205) {
      payload = await response.json();
    }
  } catch (error) {
    throwIfCancelled(error, signal);
    if (response.ok) throw invalidResponse(response.status, correlationId);
  }
  signal?.throwIfAborted();

  if (!response.ok) {
    const problem = isRecord(payload) ? payload : {};
    const violations = Array.isArray(problem.violations)
      ? problem.violations.filter(isViolation).map(({ field, rule }) => ({ field, rule }))
      : [];
    throw new ApiError({
      kind: 'http',
      status: response.status,
      code: typeof problem.code === 'string' ? problem.code : 'HTTP_ERROR',
      message:
        typeof problem.detail === 'string'
          ? problem.detail
          : `PlaySlot returned HTTP ${response.status}.`,
      correlationId:
        correlationId ?? (typeof problem.traceId === 'string' ? problem.traceId : undefined),
      violations,
    });
  }

  try {
    return decode(payload);
  } catch {
    throw invalidResponse(response.status, correlationId);
  }
}

function decodeHealth(value: unknown): BackendHealth {
  if (!isRecord(value) || typeof value.status !== 'string') {
    throw new Error('Expected an Actuator health status.');
  }
  return { status: value.status };
}

function invalidResponse(status: number, correlationId: string | undefined): ApiError {
  return new ApiError({
    kind: 'invalid-response',
    code: 'INVALID_RESPONSE',
    status,
    correlationId,
    message: 'PlaySlot returned an unexpected response.',
  });
}

function throwIfCancelled(error: unknown, signal?: AbortSignal) {
  signal?.throwIfAborted();
  if (error instanceof Error && error.name === 'AbortError') throw error;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function isViolation(value: unknown): value is Violation {
  return isRecord(value) && typeof value.field === 'string' && typeof value.rule === 'string';
}

export const apiClient = createApiClient(resolveApiUrls(import.meta.env));

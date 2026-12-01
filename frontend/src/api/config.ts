interface ApiEnvironment {
  VITE_API_BASE_URL?: string;
  VITE_HEALTH_URL?: string;
}

export interface ApiUrls {
  apiBaseUrl: string;
  healthUrl: string;
}

const defaultHealthPath = '/actuator/health';

export function resolveApiUrls(environment: ApiEnvironment): ApiUrls {
  const apiBaseUrl = validateUrl(environment.VITE_API_BASE_URL?.trim() || '/api/v1').replace(
    /\/+$/,
    '',
  );
  const defaultHealthUrl = apiBaseUrl.startsWith('/')
    ? defaultHealthPath
    : new URL(defaultHealthPath, apiBaseUrl).href;

  return {
    apiBaseUrl,
    healthUrl: validateUrl(environment.VITE_HEALTH_URL?.trim() || defaultHealthUrl),
  };
}

function validateUrl(value: string): string {
  if (!/[?#\\]/.test(value)) {
    if (value.startsWith('/') && !value.startsWith('//') && value.length > 1) {
      return value;
    }
    try {
      const absolute = new URL(value);
      if (
        ['http:', 'https:'].includes(absolute.protocol) &&
        !absolute.username &&
        !absolute.password
      ) {
        return absolute.href;
      }
    } catch {
      // Only absolute URLs and the root-relative paths checked above are supported.
    }
  }
  throw new Error('API URLs must be HTTP(S) URLs or non-root, same-origin paths.');
}

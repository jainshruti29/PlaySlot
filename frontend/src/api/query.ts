import { QueryClient, queryOptions } from '@tanstack/react-query';
import { ApiError, apiClient } from './client';

export function createQueryClient() {
  return new QueryClient({
    defaultOptions: {
      queries: {
        retry: (failureCount, error) =>
          failureCount < 2 &&
          error instanceof ApiError &&
          (error.kind === 'network' ||
            (error.kind === 'http' && error.status !== undefined && error.status >= 500)),
      },
      mutations: { retry: false },
    },
  });
}

export function backendHealthQuery(client: Pick<typeof apiClient, 'health'> = apiClient) {
  return queryOptions({
    queryKey: ['backend-health'],
    queryFn: ({ signal }) => client.health(signal),
    staleTime: 30_000,
  });
}

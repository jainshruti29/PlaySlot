import { Button } from '@mui/material';
import { useQuery } from '@tanstack/react-query';
import { backendHealthQuery } from '../api/query';

export default function BackendStatus() {
  const { data, isFetching, isPaused, isPending, isError, refetch } =
    useQuery(backendHealthQuery());
  const connected = !isError && data?.status === 'UP';
  const pending = !isPaused && (isPending || (isFetching && !connected));
  const state = pending ? 'pending' : connected ? 'connected' : 'unavailable';
  const label = pending ? 'Connecting' : connected ? 'API connected' : 'API unavailable';

  return (
    <div className="backend-status">
      <span className="backend-status-label" data-state={state} role="status">
        {label}
      </span>
      {state === 'unavailable' && (
        <Button size="small" onClick={() => void refetch()} aria-label="Retry API connection">
          Retry
        </Button>
      )}
    </div>
  );
}

import { useRef, useState } from 'react';
import type { FormEvent } from 'react';
import { Alert, Button, Stack, TextField } from '@mui/material';
import { Link, Navigate, useLocation, useNavigate } from 'react-router';
import { ApiError } from '../api/client';
import { authApi } from './authApi';
import { session, useSession } from './session';

export type AuthMode = 'login' | 'register' | 'recover' | 'verify';

const headings: Record<AuthMode, string> = {
  login: 'Sign in',
  register: 'Create your account',
  recover: 'Reset your password',
  verify: 'Verify your email',
};

function authError(error: unknown) {
  if (!(error instanceof ApiError)) return 'Something went wrong. Please try again.';
  switch (error.code) {
    case 'INVALID_CREDENTIALS':
      return 'Check your email and password and try again.';
    case 'INVALID_CHALLENGE':
      return 'This code could not be accepted. Request a new code if it has expired.';
    case 'VALIDATION_ERROR':
      return 'Check the information you entered and try again.';
    default:
      return 'PlaySlot could not complete the request. Please try again.';
  }
}

export default function AuthPage({ mode }: { mode: AuthMode }) {
  const { profile, notice } = useSession();
  const location = useLocation();
  const navigate = useNavigate();
  const [confirming, setConfirming] = useState(false);
  const [email, setEmail] = useState(mode === 'verify' ? (profile?.email ?? '') : '');
  const [error, setError] = useState('');
  const [status, setStatus] = useState('');
  const [busy, setBusy] = useState(false);
  const inFlight = useRef(false);
  const heading = headings[mode];
  const challenge = mode === 'recover' || mode === 'verify';
  const flow = mode === 'verify' ? 'email-verification' : 'password-reset';
  const asksPassword =
    mode === 'login' || mode === 'register' || (mode === 'recover' && confirming);
  const newPassword = mode !== 'login';
  const from = location.state?.from as unknown;
  const next =
    typeof from === 'string' &&
    (['/account', '/venues', '/availability', '/bookings', '/checkout'].includes(from) ||
      from.startsWith('/checkout?') ||
      /^\/bookings\/[0-9a-f-]{36}$/i.test(from))
      ? from
      : '/account';

  if (profile && (mode === 'login' || mode === 'register')) {
    return <Navigate to={next} replace />;
  }

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (inFlight.current) return;
    const form = new FormData(event.currentTarget);
    const password = String(form.get('password') ?? '');
    const code = String(form.get('code') ?? '').trim();
    setError('');
    setStatus('');
    if (
      asksPassword &&
      newPassword &&
      (!/^[^\p{Cs}]{15,128}$/u.test(password) || password.includes(String.fromCharCode(0)))
    ) {
      setError('Use 15 to 128 characters for your password.');
      return;
    }
    if (confirming && !/^[A-Za-z0-9_-]{43}$/.test(code)) {
      setError('Enter the complete code from your email.');
      return;
    }
    inFlight.current = true;
    setBusy(true);
    try {
      const address = String(form.get('email') ?? email).trim();
      if (mode === 'login') {
        await session.login(address, password);
      } else if (mode === 'register') {
        await authApi.register(address, password);
        navigate('/login', {
          replace: true,
          state: { from: next, message: 'You can now try signing in or reset your password.' },
        });
      } else if (!confirming) {
        await authApi.requestCode(flow, address);
        setConfirming(true);
        setStatus('If the account is eligible, a code will arrive by email.');
      } else {
        await authApi.confirmCode(flow, code, mode === 'recover' ? password : undefined);
        if (mode === 'verify' && profile) {
          await session.refresh();
          navigate('/account', { replace: true, state: { message: 'Email verified.' } });
        } else {
          if (profile) await session.logout();
          navigate('/login', {
            replace: true,
            state: {
              message:
                mode === 'verify'
                  ? 'Email verified. Sign in to continue.'
                  : 'Password updated. Sign in with your new password.',
            },
          });
        }
      }
    } catch (failure) {
      setError(authError(failure));
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  }

  const navigationMessage =
    typeof location.state?.message === 'string' ? location.state.message : '';
  return (
    <section className="auth-card" aria-labelledby="auth-heading">
      <h1 id="auth-heading">{heading}</h1>
      {(status || navigationMessage || (mode === 'login' && notice)) && (
        <Alert severity="info" role="status">
          {status || navigationMessage || notice}
        </Alert>
      )}
      {error && (
        <Alert severity="error" role="alert">
          {error}
        </Alert>
      )}
      <form onSubmit={(event) => void submit(event)} aria-busy={busy}>
        <Stack spacing={2}>
          {!confirming && (
            <TextField
              name="email"
              label="Email"
              type="email"
              autoComplete="email"
              required
              value={email}
              onChange={(event) => setEmail(event.target.value)}
              slotProps={{
                htmlInput: { maxLength: 254, readOnly: mode === 'verify' && !!profile },
              }}
            />
          )}
          {confirming && (
            <TextField
              name="code"
              label="Email code"
              autoComplete="one-time-code"
              autoFocus
              required
              helperText="Paste the code from your email."
              slotProps={{ htmlInput: { maxLength: 43 } }}
            />
          )}
          {asksPassword && (
            <TextField
              name="password"
              label={mode === 'recover' ? 'New password' : 'Password'}
              type="password"
              autoComplete={newPassword ? 'new-password' : 'current-password'}
              required
              helperText={newPassword ? 'Use 15 to 128 characters.' : undefined}
              slotProps={{ htmlInput: { maxLength: 256 } }}
            />
          )}
          <Button type="submit" variant="contained" loading={busy}>
            {challenge ? (confirming ? 'Confirm code' : 'Send code') : heading}
          </Button>
        </Stack>
      </form>
      <nav className="auth-links" aria-label="Account options">
        {confirming && (
          <Button
            type="button"
            disabled={busy}
            onClick={() => {
              setConfirming(false);
              setStatus('');
              setError('');
            }}
          >
            Request another code
          </Button>
        )}
        {mode === 'login' ? (
          <>
            <Link to="/register" state={{ from: next }}>
              Create an account
            </Link>
            <Link to="/recover">Forgot password?</Link>
          </>
        ) : (
          <Link to={profile ? '/account' : '/login'} state={{ from: next }}>
            {profile ? 'Back to account' : 'Back to sign in'}
          </Link>
        )}
      </nav>
    </section>
  );
}

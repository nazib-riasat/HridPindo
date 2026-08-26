import { describe, it, expect } from 'vitest';
import { humaneError, GENERIC, OFFLINE } from './humaneError.js';

/**
 * The load-bearing tests are the leak cases. C21 happened because a real
 * dashboard failure printed the Supabase project URL and a signed-in user's auth
 * UUID onto a patient's screen; these assert that specific text can never
 * reach a user again.
 */
describe('humaneError', () => {
  it('replaces the exact string that caused C21', () => {
    const real = 'FetchError: request to https://abcdefghijklmnopqrst.supabase.co/rest/v1/vitals'
      + '?patient_id=eq.7 failed, reason: getaddrinfo ENOTFOUND';
    expect(humaneError(real)).not.toContain('supabase.co');
    expect(humaneError(real)).not.toContain('abcdefghijklmnopqrst');
  });

  it('never leaks an auth UUID', () => {
    const out = humaneError('permission denied for user 8f14e45f-ceea-4a1b-9f2c-1d2e3f4a5b6c');
    expect(out).toBe(GENERIC);
    expect(out).not.toMatch(/[0-9a-f]{8}-[0-9a-f]{4}/);
  });

  it('never leaks a bearer token', () => {
    expect(humaneError('JWT invalid: eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.abc')).toBe(GENERIC);
  });

  it('never leaks database internals', () => {
    for (const raw of [
      'duplicate key value violates unique constraint "vitals_pkey"',
      'new row violates row-level security policy for table "patients"',
      'column "hrr_1min" does not exist',
      'relation "public.assessments" does not exist',
      'PostgrestException: permission denied',
    ]) {
      expect(humaneError(raw)).toBe(GENERIC);
    }
  });

  it('never leaks machine grammar', () => {
    expect(humaneError(new TypeError('x.map is not a function'))).toBe(GENERIC);
    expect(humaneError('at Object.fetchVitals (index-a1b2.js:14:22)')).toBe(GENERIC);
  });

  it('maps every network failure to one actionable sentence', () => {
    for (const raw of ['Failed to fetch', 'NetworkError when attempting to fetch resource',
                       'The request timed out', 'Load failed', 'net::ERR_INTERNET_DISCONNECTED']) {
      expect(humaneError(raw)).toBe(OFFLINE);
    }
  });

  /** The other half of the job: stripping meaning would make the product worse.
   *  These are the messages a user can actually act on. */
  it('keeps messages that were written for people', () => {
    for (const raw of ['Invalid login credentials', 'Email not confirmed',
                       'User already registered', 'Password should be at least 6 characters',
                       'Email rate limit exceeded']) {
      expect(humaneError(raw)).toBe(raw);
    }
  });

  it('accepts Errors, Supabase error objects and plain strings', () => {
    expect(humaneError({ message: 'Invalid login credentials' })).toBe('Invalid login credentials');
    expect(humaneError({ error_description: 'Email not confirmed' })).toBe('Email not confirmed');
    expect(humaneError(new Error('Failed to fetch'))).toBe(OFFLINE);
  });

  it('falls back when there is no usable message', () => {
    expect(humaneError(null)).toBe(GENERIC);
    expect(humaneError({})).toBe(GENERIC);
    expect(humaneError('')).toBe(GENERIC);
    expect(humaneError(undefined, 'Could not save.')).toBe('Could not save.');
  });

  it('treats a long dump as a dump', () => {
    expect(humaneError('x'.repeat(400))).toBe(GENERIC);
  });
});

/**
 * Turn whatever an exception carried into something a person can act on.
 *
 * **Mirrors `humaneMessage()` in `ui/Components.kt`.** Android got this in C21,
 * after a failed dashboard load printed the Supabase project URL and the signed-in
 * user's auth UUID onto a patient's screen. The web was never given the same
 * treatment, so ~40 call sites still render `err.message` directly — the same
 * defect, a different client.
 *
 * ### What counts as a leak
 * Three kinds of text should never reach a user:
 *  - **Infrastructure** — project URLs, hostnames, table names, SQL. It tells an
 *    attacker where to aim and tells a patient nothing.
 *  - **Identifiers** — auth UUIDs and bearer tokens. On a shared or shoulder-
 *    surfed screen these are credentials.
 *  - **Machine grammar** — `TypeError`, `PostgrestException`, stack frames. A
 *    person cannot act on them, so they read as "the app is broken" regardless of
 *    whether the real cause was a dropped connection.
 *
 * ### What is deliberately kept
 * A message written *for a human* passes through unchanged. Supabase sends real
 * ones — "Invalid login credentials", "Email not confirmed", "User already
 * registered" — and replacing those with a generic line would make the product
 * worse, not safer. The rule is to strip machine detail, not to strip meaning.
 *
 * The raw error still goes to the console, where a developer can read it.
 */

const NETWORKISH = [
  'failed to fetch', 'networkerror', 'network error', 'unable to resolve host',
  'failed to connect', 'timeout', 'timed out', 'no address associated',
  'network is unreachable', 'connection reset', 'unknownhost', 'err_internet_disconnected',
  'load failed',
];

/** Messages Supabase writes for people. Kept verbatim — they are the useful ones. */
const HUMAN_PASSTHROUGH = [
  'invalid login credentials',
  'email not confirmed',
  'user already registered',
  'password should be at least',
  'email rate limit exceeded',
  'for security purposes',
  'token has expired',
  'invalid or expired',
  'new password should be different',
  'unable to validate email address',
  'signups not allowed',
];

/** JS runtime errors. The class name lives on `err.name`, NOT in `err.message`,
 *  so matching the message alone lets "x.map is not a function" straight through
 *  — which is exactly what the test caught. */
const RUNTIME_NAMES = ['TypeError', 'ReferenceError', 'SyntaxError', 'RangeError', 'EvalError', 'URIError'];
const RUNTIME_PHRASES = [
  'is not a function', 'is not defined', 'cannot read propert', 'cannot access',
  'undefined is not', 'null is not', 'is not iterable', 'invalid array length',
  'unexpected token', 'circular structure',
];

const UUID_RE = /[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/i;
// Class names, and stack frames in either form: "at Object.fetchVitals (…)" —
// note the dot, which a bare \w+ does not match — or a bundled "file.js:14:22".
const EXCEPTION_RE = /\b[A-Za-z]*(Error|Exception)\b|\bat\s+\S+\s*\(|\.[jt]sx?:\d+(:\d+)?/;
const JWT_RE = /eyJ[A-Za-z0-9_-]{10,}/;

export const GENERIC = 'Something went wrong. Please try again.';
export const OFFLINE = 'Could not reach the server. Check your connection and try again.';

/**
 * @param {unknown} err  an Error, a Supabase error object, or a string
 * @param {string} [fallback] shown when the message is unusable
 */
export function humaneError(err, fallback = GENERIC) {
  if (err == null) return fallback;
  // A JS runtime error is machine detail whatever its message says.
  if (typeof err === 'object' && err.name && RUNTIME_NAMES.includes(err.name)) return fallback;
  const raw = typeof err === 'string'
    ? err
    : (err.message || err.error_description || err.error || err.msg || '');
  if (!raw || typeof raw !== 'string') return fallback;

  const low = raw.toLowerCase();
  if (NETWORKISH.some((n) => low.includes(n))) return OFFLINE;
  if (RUNTIME_PHRASES.some((r) => low.includes(r))) return fallback;
  if (HUMAN_PASSTHROUGH.some((h) => low.includes(h))) return raw;

  // Anything carrying infrastructure, an identifier or machine grammar is
  // internal detail rather than a message written for a person.
  const technical = low.includes('http')
    || low.includes('supabase.co')
    || low.includes('postgrest')
    || low.includes('duplicate key')
    || low.includes('violates')
    || low.includes('relation ')
    || low.includes('column ')
    || /\b(row-level security|rls|permission denied|jwt)\b/.test(low)
    || UUID_RE.test(raw)
    || JWT_RE.test(raw)
    || EXCEPTION_RE.test(raw);
  if (technical) return fallback;

  // Very long text is a dump, not a sentence.
  if (raw.length > 200) return fallback;
  return raw;
}

/**
 * Log the real error for a developer, return the safe one for the screen.
 * Use at every catch site that renders — one call replaces the leak.
 */
export function reportError(context, err, fallback = GENERIC) {
  // eslint-disable-next-line no-console
  console.error(`[${context}]`, err);
  return humaneError(err, fallback);
}

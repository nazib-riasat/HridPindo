import { useEffect, useMemo, useState } from 'react';
import { humaneError } from '../lib/humaneError';
import { supabase } from '../lib/supabase';
import { useAuth } from '../context/AuthContext';
import {
  decodeRrBlob, hrEnvelope, poincarePoints, poincareSd, tachogramPoints,
  nightBands, timeLabel, ECG_DEFAULTS, ecgPxPerSec, ecgUvToPx, calibrationPulse,
  ecgBaseline, ecgOverflowMv,
  ecgGrid, decodeEcgChunk,
} from '../lib/wearMath';

/**
 * Block 3.7 / Block 4 — the continuous-wear report.
 *
 * The artefact that is supposed to make a cardiologist want to use this: an
 * 18-hour HR envelope, a tachogram, an activity strip on the same time axis, a
 * Poincaré plot, the segments worth their own reading, and the underlying
 * waveform reachable from any of them.
 *
 * ### Two rules shape every pixel here
 *
 * **1. It must be legible without being taught our UI (§5.5).** So: time-of-day
 * axes rather than elapsed seconds; a Holter-style min/mean/max envelope;
 * day/night shading; Task Force (1996) HRV names; and an ECG strip at the
 * universal 25 mm/s · 10 mm/mV with a 1 mV calibration pulse and a printed
 * scale. We follow the display *conventions*; we never claim conformance to a
 * standard — that is a regulatory word.
 *
 * **2. It describes; it never interprets (§6).** Every flag arrives from the
 * server carrying the rule that produced it, and that rule is rendered next to
 * it — not in a tooltip, not in a footnote. There is no severity colour, no
 * "abnormal" styling, and no ranking of patients against a reference range.
 * The lead label says exactly what the hardware is: one dry-electrode chest
 * lead, never drawn as or beside a 12-lead layout.
 *
 * Every HRV number is rendered with its **window length and artefact rate**,
 * because an HRV value without its artefact rate is uninterpretable, and
 * quoting one without it is how consumer apps lose clinical credibility.
 */
export default function WearReport({ session, patient, onClose }) {
  const [state, setState] = useState({ loading: true, rollups: [], features: null, segments: [], rr: [], chunks: [], error: null });

  useEffect(() => {
    let cancelled = false;
    (async () => {
      try {
        const [{ data: rollups }, { data: features }, { data: segments }, { data: chunks }] = await Promise.all([
          supabase.from('hr_minute_rollups').select('*').eq('session_id', session.id).order('minute'),
          supabase.from('hr_features').select('*').eq('session_id', session.id).order('window_start', { ascending: false }).limit(1),
          supabase.from('hr_segments').select('*').eq('session_id', session.id).order('t_start'),
          supabase.from('hr_signal_chunks').select('*').eq('session_id', session.id).order('t_start'),
        ]);

        // The full beat-to-beat series lives in Storage as one blob (~150 KB):
        // 75 000 beats as rows would reintroduce exactly the problem the
        // per-minute rollups solved.
        let rr = [];
        if (session.rr_blob_path) {
          const { data: signed } = await supabase.storage.from('hr-raw')
            .createSignedUrl(session.rr_blob_path, 300);
          if (signed?.signedUrl) {
            const res = await fetch(signed.signedUrl);
            if (res.ok) rr = decodeRrBlob(await res.arrayBuffer());
          }
        }
        if (!cancelled) {
          setState({
            loading: false, rollups: rollups || [], features: features?.[0] || null,
            segments: segments || [], rr, chunks: chunks || [], error: null,
          });
        }
      } catch (e) {
        if (!cancelled) setState((s) => ({ ...s, loading: false, error: humaneError(e) }));
      }
    })();
    return () => { cancelled = true; };
  }, [session.id, session.rr_blob_path]);

  const startMs = new Date(session.started_at).getTime();
  const endMs = session.ended_at ? new Date(session.ended_at).getTime() : startMs;
  const envelope = useMemo(() => hrEnvelope(state.rollups, 15), [state.rollups]);
  const sd = useMemo(() => poincareSd(state.rr), [state.rr]);
  const f = state.features;

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
      <ReportHeader session={session} patient={patient} features={f} onClose={onClose} />

      {state.loading && <Note>Loading the recording…</Note>}
      {state.error && <Note tone="danger">Could not load this recording: {state.error}</Note>}

      {!state.loading && state.rollups.length === 0 && (
        <Note>
          No summary has arrived for this recording yet. The patient's phone uploads it on any
          connection — this appears as soon as it syncs.
        </Note>
      )}

      {envelope.length > 0 && (
        <>
          <EnvelopeChart envelope={envelope} startMs={startMs} endMs={endMs} />
          <ActigraphyStrip rollups={state.rollups} startMs={startMs} endMs={endMs} />
        </>
      )}

      {state.rr.length > 1 && (
        <>
          <Tachogram rr={state.rr} startMs={startMs} />
          <PoincarePlot rr={state.rr} sd={sd} features={f} />
        </>
      )}

      <HrvTable features={f} sd={sd} beats={state.rr.length} />
      <SegmentList segments={state.segments} />
      <WaveformViewer session={session} chunks={state.chunks} patientId={patient?.id} />
      <Provenance session={session} features={f} />
    </div>
  );
}

// ── header ────────────────────────────────────────────────────────────────

function ReportHeader({ session, patient, features, onClose }) {
  const start = new Date(session.started_at);
  const end = session.ended_at ? new Date(session.ended_at) : null;
  const hours = end ? ((end - start) / 3600000).toFixed(1) : '—';
  return (
    <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', gap: 12, flexWrap: 'wrap' }}>
      <div>
        <div style={{ fontSize: 17, fontWeight: 700, color: 'var(--text)' }}>
          Continuous recording — {start.toLocaleDateString([], { dateStyle: 'medium' })}
        </div>
        <div style={{ fontSize: 12.5, color: 'var(--text-muted)', marginTop: 3 }}>
          {patient?.full_name ? `${patient.full_name} · ` : ''}
          {timeLabel(start.getTime())}{end ? `–${timeLabel(end.getTime())}` : ''} · {hours} h
          {session.device_name ? ` · ${session.device_name}` : ''}
          {features?.artefact_pct != null ? ` · ${features.artefact_pct.toFixed(1)}% beats corrected` : ''}
        </div>
      </div>
      <div style={{ display: 'flex', gap: 8 }} className="no-print">
        <button onClick={() => window.print()} style={btnStyle}>Print / PDF</button>
        {onClose && <button onClick={onClose} style={btnStyle}>Close</button>}
      </div>
    </div>
  );
}

// ── HR envelope (Holter style) ────────────────────────────────────────────

function EnvelopeChart({ envelope, startMs, endMs }) {
  const W = 900, H = 210, PAD = { l: 44, r: 12, t: 12, b: 26 };
  const lo = Math.min(...envelope.map((e) => e.min ?? e.mean)) - 5;
  const hi = Math.max(...envelope.map((e) => e.max ?? e.mean)) + 5;
  const x = (t) => PAD.l + ((t - startMs) / Math.max(1, endMs - startMs)) * (W - PAD.l - PAD.r);
  const y = (v) => PAD.t + (1 - (v - lo) / Math.max(1, hi - lo)) * (H - PAD.t - PAD.b);

  const band = envelope.map((e) => `${x(e.t)},${y(e.max ?? e.mean)}`).join(' ')
    + ' ' + [...envelope].reverse().map((e) => `${x(e.t)},${y(e.min ?? e.mean)}`).join(' ');
  const meanPath = envelope.map((e, i) => `${i ? 'L' : 'M'} ${x(e.t)} ${y(e.mean)}`).join(' ');

  return (
    <Panel
      title="Heart rate across the recording"
      sub="Shaded band = minimum to maximum in each 15-minute epoch; line = mean. Shaded columns are night hours."
    >
      <svg viewBox={`0 0 ${W} ${H}`} style={{ width: '100%', height: 'auto' }} role="img"
           aria-label="Heart rate envelope across the recording">
        {nightBands(startMs, endMs).map((b, i) => (
          <rect key={i} x={x(b.from)} y={PAD.t} width={Math.max(0, x(b.to) - x(b.from))}
                height={H - PAD.t - PAD.b} fill="var(--bg-subtle)" />
        ))}
        {yTicks(lo, hi).map((v) => (
          <g key={v}>
            <line x1={PAD.l} x2={W - PAD.r} y1={y(v)} y2={y(v)} stroke="var(--border)" strokeWidth="0.5" />
            <text x={PAD.l - 6} y={y(v) + 3.5} textAnchor="end" fontSize="10" fill="var(--text-muted)">{v}</text>
          </g>
        ))}
        <polygon points={band} fill="var(--accent)" opacity="0.18" />
        <path d={meanPath} fill="none" stroke="var(--accent)" strokeWidth="1.6" />
        {timeTicks(startMs, endMs).map((t) => (
          <text key={t} x={x(t)} y={H - 8} textAnchor="middle" fontSize="10" fill="var(--text-muted)">
            {timeLabel(t)}
          </text>
        ))}
        <text x={10} y={PAD.t + 8} fontSize="10" fill="var(--text-muted)">bpm</text>
      </svg>
    </Panel>
  );
}

// ── actigraphy ────────────────────────────────────────────────────────────

/**
 * The single highest-value panel we can add (§5.5): aligned under the HR plot on
 * the same time axis, it turns "HR was 130" into "HR was 130 while walking".
 * Without it an HR excursion is uninterpretable.
 */
function ActigraphyStrip({ rollups, startMs, endMs }) {
  const withActivity = rollups.filter((r) => r.activity_counts != null);
  const W = 900, H = 64, PAD = { l: 44, r: 12, t: 6, b: 14 };
  const x = (t) => PAD.l + ((t - startMs) / Math.max(1, endMs - startMs)) * (W - PAD.l - PAD.r);

  if (withActivity.length === 0) {
    return (
      <Panel title="Movement" sub="Aligned to the heart-rate axis above.">
        <div style={{ fontSize: 12.5, color: 'var(--text-muted)', padding: '6px 0' }}>
          No movement data in this recording — the accelerometer was not captured. Heart-rate
          changes below cannot be read as exertion or rest without it.
        </div>
      </Panel>
    );
  }
  const max = Math.max(...withActivity.map((r) => r.activity_counts)) || 1;
  return (
    <Panel title="Movement" sub="Accelerometer activity per minute, on the same time axis as the heart rate above.">
      <svg viewBox={`0 0 ${W} ${H}`} style={{ width: '100%', height: 'auto' }} role="img" aria-label="Activity per minute">
        {withActivity.map((r, i) => {
          const t = new Date(r.minute).getTime();
          const h = (r.activity_counts / max) * (H - PAD.t - PAD.b);
          return <rect key={i} x={x(t)} y={H - PAD.b - h} width={1.5} height={h} fill="var(--teal)" opacity="0.75" />;
        })}
      </svg>
    </Panel>
  );
}

// ── tachogram + Poincaré ──────────────────────────────────────────────────

function Tachogram({ rr, startMs }) {
  const pts = useMemo(() => tachogramPoints(rr, startMs), [rr, startMs]);
  if (!pts.length) return null;
  const W = 900, H = 180, PAD = { l: 44, r: 12, t: 12, b: 26 };
  const t0 = pts[0].t, t1 = pts[pts.length - 1].t;
  const lo = Math.min(...pts.map((p) => p.rr)), hi = Math.max(...pts.map((p) => p.rr));
  const x = (t) => PAD.l + ((t - t0) / Math.max(1, t1 - t0)) * (W - PAD.l - PAD.r);
  const y = (v) => PAD.t + (1 - (v - lo) / Math.max(1, hi - lo)) * (H - PAD.t - PAD.b);
  return (
    <Panel title="Tachogram" sub="Interval between consecutive beats (R-R, ms) against time of day.">
      <svg viewBox={`0 0 ${W} ${H}`} style={{ width: '100%', height: 'auto' }} role="img" aria-label="R-R interval tachogram">
        {yTicks(lo, hi).map((v) => (
          <g key={v}>
            <line x1={PAD.l} x2={W - PAD.r} y1={y(v)} y2={y(v)} stroke="var(--border)" strokeWidth="0.5" />
            <text x={PAD.l - 6} y={y(v) + 3.5} textAnchor="end" fontSize="10" fill="var(--text-muted)">{v}</text>
          </g>
        ))}
        {pts.map((p, i) => <circle key={i} cx={x(p.t)} cy={y(p.rr)} r="0.7" fill="var(--accent)" opacity="0.6" />)}
        {timeTicks(t0, t1).map((t) => (
          <text key={t} x={x(t)} y={H - 8} textAnchor="middle" fontSize="10" fill="var(--text-muted)">{timeLabel(t)}</text>
        ))}
        <text x={10} y={PAD.t + 8} fontSize="10" fill="var(--text-muted)">ms</text>
      </svg>
    </Panel>
  );
}

function PoincarePlot({ rr, sd }) {
  const pts = useMemo(() => poincarePoints(rr), [rr]);
  if (pts.length < 2 || !sd) return null;
  const S = 300, PAD = 34;
  const all = pts.flatMap((p) => [p.x, p.y]);
  const lo = Math.min(...all), hi = Math.max(...all);
  const sc = (v) => PAD + ((v - lo) / Math.max(1, hi - lo)) * (S - PAD * 2);
  return (
    <Panel title="Poincaré plot" sub={`Each beat interval against the next. SD1 ${sd.sd1.toFixed(1)} ms · SD2 ${sd.sd2.toFixed(1)} ms.`}>
      <svg viewBox={`0 0 ${S} ${S}`} style={{ width: '100%', maxWidth: 320, height: 'auto' }} role="img"
           aria-label="Poincaré plot of consecutive R-R intervals">
        <line x1={PAD} y1={S - PAD} x2={S - PAD} y2={PAD} stroke="var(--border)" strokeDasharray="3 3" />
        {pts.map((p, i) => <circle key={i} cx={sc(p.x)} cy={S - sc(p.y)} r="1" fill="var(--accent)" opacity="0.45" />)}
        <text x={S / 2} y={S - 6} textAnchor="middle" fontSize="10" fill="var(--text-muted)">RRₙ (ms)</text>
        <text x={10} y={S / 2} fontSize="10" fill="var(--text-muted)" transform={`rotate(-90 10 ${S / 2})`}>RRₙ₊₁ (ms)</text>
      </svg>
    </Panel>
  );
}

// ── HRV table ─────────────────────────────────────────────────────────────

function HrvTable({ features, sd, beats }) {
  if (!features && !sd) return null;
  const windowMin = features?.window_sec ? Math.round(features.window_sec / 60) : null;
  const rows = [
    ['Mean heart rate', features?.mean_hr, 'bpm'],
    ['Lowest / highest', features && `${features.min_hr ?? '—'} / ${features.max_hr ?? '—'}`, 'bpm'],
    ['Lowest sustained (5 min)', features?.lowest_sustained_hr, 'bpm'],
    ['SDNN', features?.sdnn ?? sd?.sdnn, 'ms'],
    ['RMSSD', features?.rmssd ?? sd?.rmssd, 'ms'],
    ['pNN50', features?.pnn50, '%'],
    ['SD1 / SD2', sd && `${sd.sd1.toFixed(1)} / ${sd.sd2.toFixed(1)}`, 'ms'],
    ['Night / day mean', features && `${fmt(features.nocturnal_hr)} / ${fmt(features.day_hr)}`, 'bpm'],
  ];
  return (
    <Panel
      title="Heart-rate variability"
      sub="Task Force (ESC/NASPE 1996) time-domain measures. Descriptive only — no reference ranges are applied."
    >
      <table style={{ width: '100%', fontSize: 12.5, borderCollapse: 'collapse' }}>
        <tbody>
          {rows.filter(([, v]) => v != null && v !== '').map(([label, v, unit]) => (
            <tr key={label} style={{ borderBottom: '1px solid var(--border)' }}>
              <td style={{ padding: '5px 0', color: 'var(--text-muted)' }}>{label}</td>
              <td style={{ padding: '5px 0', textAlign: 'right', color: 'var(--text)', fontWeight: 600 }}>
                {typeof v === 'number' ? v.toFixed(1) : v} <span style={{ fontWeight: 400, color: 'var(--text-muted)' }}>{unit}</span>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
      {/* Non-negotiable: the window and the artefact rate travel with the numbers. */}
      <div style={{ fontSize: 11.5, color: 'var(--text-muted)', marginTop: 8, lineHeight: 1.5 }}>
        Analysis window {windowMin != null ? `${windowMin} min` : '—'}
        {beats ? ` · ${beats.toLocaleString()} beats` : ''}
        {features?.artefact_pct != null ? ` · ${features.artefact_pct.toFixed(1)}% of beats corrected as artefact` : ''}
        {features?.night_start_hour != null
          ? ` · night defined as ${String(features.night_start_hour).padStart(2, '0')}:00–${String(features.night_end_hour).padStart(2, '0')}:00`
          : ''}
        . An HRV value cannot be read without its analysis window and artefact rate.
      </div>
    </Panel>
  );
}

// ── segments ──────────────────────────────────────────────────────────────

/**
 * The "worth a look" list. Explicitly a triage aid for the clinician's own
 * reading (§5) — the rule that produced each entry is printed beside it, and
 * nothing is styled as severity, because a colour would be an interpretation.
 */
function SegmentList({ segments }) {
  if (!segments?.length) return null;
  const label = {
    highest_hr: 'Highest heart rate',
    lowest_hr: 'Lowest heart rate',
    longest_rr_interval: 'Longest interval between beats',
    most_irregular_rr: 'Largest change between consecutive intervals',
    lowest_signal_quality: 'Lowest signal coverage',
  };
  const unit = { highest_hr: 'bpm', lowest_hr: 'bpm', longest_rr_interval: 'ms', most_irregular_rr: '%', lowest_signal_quality: '' };
  return (
    <Panel
      title="Segments worth your own review"
      sub="Ranked within this recording. These are descriptions of the signal, not findings — the rule that selected each one is shown with it."
    >
      <div style={{ display: 'flex', flexDirection: 'column', gap: 9 }}>
        {segments.map((s) => (
          <div key={s.id} style={{ borderBottom: '1px solid var(--border)', paddingBottom: 8 }}>
            <div style={{ display: 'flex', justifyContent: 'space-between', gap: 10, fontSize: 12.5 }}>
              <span style={{ color: 'var(--text)', fontWeight: 600 }}>{label[s.descriptor] || s.descriptor}</span>
              <span style={{ color: 'var(--text)' }}>
                {s.value != null ? `${Number(s.value).toFixed(unit[s.descriptor] === '' ? 2 : 0)} ${unit[s.descriptor] ?? ''}` : ''}
              </span>
            </div>
            <div style={{ fontSize: 11.5, color: 'var(--text-muted)', marginTop: 2 }}>
              {timeLabel(new Date(s.t_start).getTime())}–{timeLabel(new Date(s.t_end).getTime())} · {s.rule}
            </div>
          </div>
        ))}
      </div>
    </Panel>
  );
}

// ── waveform ──────────────────────────────────────────────────────────────

/**
 * The ECG strip, at the conventions a cardiologist reads without being taught
 * (§5.5). Chunks the phone has already uploaded render immediately; anything
 * else is requested, and the UI is explicit that this is asynchronous because
 * the phone may be offline for hours.
 */
/**
 * A wear the STRAP recorded on its own has no waveform and never will — its
 * internal memory holds R-R intervals only (BLOCK3 §1.7). Offering to request
 * one would be offering something that cannot arrive, and a doctor waiting on it
 * would wait forever. Say so instead.
 */
function isPhonelessWear(session) {
  return session?.context === 'phoneless' || session?.device_source === 'ble_strap_internal';
}

function WaveformViewer({ session, chunks, patientId }) {
  const { profile } = useAuth();
  const [samples, setSamples] = useState(null);
  const [busy, setBusy] = useState(false);
  const [requested, setRequested] = useState(false);
  const [err, setErr] = useState(null);
  const ecgChunks = (chunks || []).filter((c) => c.channel === 'ecg');

  const load = async (chunk) => {
    setBusy(true); setErr(null);
    try {
      const { data: signed } = await supabase.storage.from('hr-raw').createSignedUrl(chunk.storage_path, 300);
      const res = await fetch(signed.signedUrl);
      const buf = await res.arrayBuffer();
      setSamples({ values: decodeEcgChunk(buf), rate: chunk.sample_rate, t: chunk.t_start });
    } catch (e) {
      setErr(humaneError(e));
    } finally { setBusy(false); }
  };

  const request = async () => {
    setBusy(true); setErr(null);
    // requested_by must be the app users.id — the RLS policy checks it against
    // app_current_user_id(), and a mismatch is silently rejected (a missing or
    // failing policy for a verb matches zero rows and reports success:
    // IMPROVEMENTS A10). profile.id is that id.
    const { error } = await supabase.from('signal_requests').insert({
      session_id: session.id,
      patient_id: patientId ?? session.patient_id,
      t_start: session.started_at,
      t_end: session.ended_at || session.started_at,
      channel: 'ecg',
      requested_by: profile?.id,
    });
    if (error) setErr(humaneError(error)); else setRequested(true);
    setBusy(false);
  };

  return (
    <Panel
      title="ECG"
      sub="Single bipolar chest lead (≈ Lead I), dry textile electrodes. 25 mm/s · 10 mm/mV."
    >
      {isPhonelessWear(session) ? (
        <div style={{ fontSize: 12.5, color: 'var(--text-muted)' }}>
          This recording was made by the strap on its own, without the phone. The strap stores
          beat-to-beat intervals only, so there is <strong>no ECG for this wear</strong> — the
          heart-rate and variability above are the complete record. A wear with the phone in range
          captures ECG as well.
        </div>
      ) : ecgChunks.length === 0 ? (
        <div style={{ fontSize: 12.5, color: 'var(--text-muted)' }}>
          {requested
            ? 'Requested — this appears the next time the patient opens the app or their phone syncs. It may take hours if they are offline.'
            : 'No waveform has been uploaded for this recording. Full signal stays on the patient’s phone until it is asked for.'}
          {!requested && (
            <div className="no-print" style={{ marginTop: 8 }}>
              <button onClick={request} disabled={busy} style={btnStyle}>Request the waveform</button>
            </div>
          )}
        </div>
      ) : (
        <>
          <div className="no-print" style={{ display: 'flex', gap: 6, flexWrap: 'wrap', marginBottom: 10 }}>
            {ecgChunks.slice(0, 40).map((c) => (
              <button key={`${c.channel}-${c.chunk_seq}`} onClick={() => load(c)} disabled={busy} style={chipStyle}>
                {timeLabel(new Date(c.t_start).getTime())}
              </button>
            ))}
          </div>
          {samples && <EcgStrip samples={samples} />}
        </>
      )}
      {err && <div style={{ fontSize: 12, color: 'var(--danger)', marginTop: 8 }}>{err}</div>}
    </Panel>
  );
}

function EcgStrip({ samples }) {
  const opts = ECG_DEFAULTS;
  const pxs = ecgPxPerSec(opts);
  const grid = ecgGrid(opts);
  const seconds = 10;
  const shown = samples.values.slice(0, samples.rate * seconds);
  const W = seconds * pxs + 130; // room for the calibration pulse
  const H = 40 * opts.pxPerMm;
  const mid = H / 2;
  const calW = 0.6 * pxs;

  // Raw ECG is not centred on zero. It carries a standing offset that varies
  // with electrode contact, and at 10 mm/mV this strip can only show ±2 mV.
  // Drawn uncorrected the trace left the viewport and painted over the rest of
  // the report. Centre on the window's own baseline, then clip — and say so
  // when clipping happened, because a trimmed waveform that does not admit it
  // is a lie about the recording.
  const baseline = ecgBaseline(shown);
  const overflowMv = ecgOverflowMv(shown, 40, opts);
  const clipId = `ecgClip-${samples.t}`;

  const path = shown.map((uv, i) => {
    const x = calW + 20 + (i / samples.rate) * pxs;
    return `${i ? 'L' : 'M'} ${x.toFixed(1)} ${(mid + ecgUvToPx(uv - baseline, opts)).toFixed(1)}`;
  }).join(' ');

  return (
    <div style={{ overflowX: 'auto' }}>
      <svg width={W} height={H} style={{ background: 'var(--surface)' }} role="img"
           aria-label="Electrocardiogram strip, single chest lead">
        <defs>
          <pattern id="ecgFine" width={grid.fine} height={grid.fine} patternUnits="userSpaceOnUse">
            <path d={`M ${grid.fine} 0 L 0 0 0 ${grid.fine}`} fill="none" stroke="var(--danger)" strokeWidth="0.3" opacity="0.25" />
          </pattern>
          <pattern id="ecgBold" width={grid.bold} height={grid.bold} patternUnits="userSpaceOnUse">
            <rect width={grid.bold} height={grid.bold} fill="url(#ecgFine)" />
            <path d={`M ${grid.bold} 0 L 0 0 0 ${grid.bold}`} fill="none" stroke="var(--danger)" strokeWidth="0.7" opacity="0.35" />
          </pattern>
          {/* Hard bound on the trace. Without it a single artefact spike drew
              outside the SVG and over the surrounding report. */}
          <clipPath id={clipId}>
            <rect x="0" y="0" width={W} height={H} />
          </clipPath>
        </defs>
        <rect width={W} height={H} fill="url(#ecgBold)" />
        {/* The 1 mV calibration pulse: its absence is the first thing a
            cardiologist notices, so it is drawn on every strip. */}
        <g transform={`translate(10 ${mid})`}>
          <path d={calibrationPulse(opts)} fill="none" stroke="var(--text)" strokeWidth="1.2" />
        </g>
        <path d={path} fill="none" stroke="var(--text)" strokeWidth="1.1" clipPath={`url(#${clipId})`} />
        {overflowMv > 0 && (
          <text x={W - 10} y={14} fontSize="10" textAnchor="end" fill="var(--danger)">
            trace exceeds the strip by {overflowMv.toFixed(1)} mV
          </text>
        )}
        <text x={10} y={14} fontSize="10" fill="var(--text-muted)">
          25 mm/s · 10 mm/mV · 1 mV calibration · single chest lead (≈ Lead I), dry electrodes
        </text>
        <text x={10} y={H - 6} fontSize="10" fill="var(--text-muted)">
          {timeLabel(new Date(samples.t).getTime())}
        </text>
      </svg>
    </div>
  );
}

// ── provenance ────────────────────────────────────────────────────────────

/** §5.5 requires the export to carry patient, window, device, analysis version
 *  and artefact rate on its face — so a printed page is self-describing months
 *  later, and a v1 report can never be confused with a v2 one. */
function Provenance({ session, features }) {
  return (
    <div style={{ fontSize: 11, color: 'var(--text-muted)', lineHeight: 1.6, borderTop: '1px solid var(--border)', paddingTop: 10 }}>
      Recording {session.id.slice(0, 8)} · device {session.device_name || 'unknown'} ·
      analysis version {features?.analysis_version ?? session.analysis_version ?? '—'} ·
      {features?.artefact_pct != null ? ` ${features.artefact_pct.toFixed(1)}% beats corrected ·` : ''}
      {session.dropped_frames ? ` ${session.dropped_frames} frames dropped during capture ·` : ''}
      {' '}wellness-grade monitoring, not a diagnostic device. This report describes the recorded
      signal; it does not interpret it. Any clinical conclusion is the reviewing clinician's.
    </div>
  );
}

// ── small shared bits ─────────────────────────────────────────────────────

function Panel({ title, sub, children }) {
  return (
    <section style={{ background: 'var(--surface)', border: '1px solid var(--border)', borderRadius: 12, padding: 14 }}>
      <div style={{ fontSize: 13.5, fontWeight: 700, color: 'var(--text)' }}>{title}</div>
      {sub && <div style={{ fontSize: 11.5, color: 'var(--text-muted)', margin: '3px 0 10px' }}>{sub}</div>}
      {children}
    </section>
  );
}

function Note({ children, tone }) {
  return (
    <div style={{
      fontSize: 12.5, padding: 10, borderRadius: 10,
      background: 'var(--bg-subtle)', border: '1px solid var(--border)',
      color: tone === 'danger' ? 'var(--danger)' : 'var(--text-muted)',
    }}>{children}</div>
  );
}

const btnStyle = {
  fontSize: 12.5, padding: '6px 12px', borderRadius: 8, cursor: 'pointer',
  border: '1px solid var(--border)', background: 'var(--surface-alt)', color: 'var(--text)',
  fontFamily: 'var(--font-sans)',
};

const chipStyle = { ...btnStyle, padding: '4px 9px', fontSize: 11.5 };

const fmt = (v) => (v == null ? '—' : Number(v).toFixed(0));

function yTicks(lo, hi) {
  const step = Math.max(5, Math.round((hi - lo) / 4 / 5) * 5);
  const out = [];
  for (let v = Math.ceil(lo / step) * step; v <= hi; v += step) out.push(v);
  return out;
}

function timeTicks(t0, t1, count = 6) {
  const out = [];
  for (let i = 0; i <= count; i++) out.push(t0 + ((t1 - t0) * i) / count);
  return out;
}

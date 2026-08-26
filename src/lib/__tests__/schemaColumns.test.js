/**
 * Guard: every column named in a PostgREST `.select()` must exist in schema.sql.
 *
 * ### Why this test exists
 * `ProgrammePane` selected `duration_sec` from `hr_sessions`. That column has
 * never existed. PostgREST answers 400, and the call site destructured only
 * `data` — so the error vanished, `zoneByDay` stayed empty, and the in-zone
 * intensity component of the adherence score silently never computed. Nothing
 * threw, nothing logged, and the interface showed a plausible score (defect
 * C54, the same "silent success" signature as C35, C41 and C51).
 *
 * A unit test could not catch it: the query is correct JavaScript and the
 * component renders. Only comparing the query text against the schema catches
 * it, which is what this does — statically, with no database.
 *
 * ### What it deliberately does not do
 * It does not check filters, RLS, or types, and a passing run does not mean the
 * query returns rows. It answers exactly one question: does every column named
 * here exist? That is the question C54 got wrong.
 */
import { describe, it, expect } from 'vitest';
import { readFileSync, readdirSync, statSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..', '..', '..');

/** Table -> Set(columns), from CREATE TABLE plus every later ADD COLUMN. */
function schemaColumns() {
  // Strip line comments first. A prose semicolon inside one ("height already
  // exists on patients; waist did not") otherwise terminates the statement as
  // far as any regex is concerned, silently truncating the ALTER that follows —
  // which is how this guard first reported a column that plainly exists.
  // Split on \r?\n, not '\n': on a CRLF checkout the stray \r defeats the
  // comment regex (`.` never matches \r, so `--.*$` cannot reach the line end)
  // and the truncation above comes back.
  const sql = readFileSync(join(ROOT, 'supabase', 'schema.sql'), 'utf8')
    .split(/\r?\n/).map((l) => l.replace(/--.*$/, '')).join('\n');
  const tables = new Map();

  const create = /CREATE TABLE (?:IF NOT EXISTS )?(?:public\.)?(\w+)\s*\(([\s\S]*?)\n\s*\);/gi;
  for (let m; (m = create.exec(sql));) {
    const cols = tables.get(m[1]) ?? new Set();
    for (const raw of m[2].split('\n')) {
      // Strip trailing comments, then take every `name TYPE` pair on the line —
      // the schema packs several per line ("hr_min SMALLINT, hr_mean REAL").
      const line = raw.trim();
      if (!line || /^(PRIMARY|UNIQUE|FOREIGN|CHECK|CONSTRAINT|EXCLUDE)\b/i.test(line)) continue;
      // A type may be a lowercase user-defined enum ("current_risk risk_level"),
      // so the type token cannot be required to start uppercase. Instead, take
      // any `name type` pair and reject SQL keywords by name.
      const pairs = /(?:^|,)\s*"?([a-z_][a-z0-9_]*)"?\s+([A-Za-z][\w ]*)/g;
      const KEYWORD = /^(default|not|references|on|check|generated|collate)$/i;
      for (let c; (c = pairs.exec(line));) if (!KEYWORD.test(c[1])) cols.add(c[1]);
    }
    tables.set(m[1], cols);
  }

  // One ALTER TABLE may carry several ADD COLUMN clauses, and only the first
  // is preceded by the table name. Scan statement by statement and carry the
  // table across the clauses — missing this hid 30 real columns and would have
  // made the guard below fail on valid code until someone deleted it.
  const stmt = /ALTER TABLE (?:IF EXISTS )?(?:public\.)?(\w+)([\s\S]*?);/gi;
  for (let m; (m = stmt.exec(sql));) {
    const add = /ADD COLUMN (?:IF NOT EXISTS )?"?(\w+)"?/gi;
    for (let c; (c = add.exec(m[2]));) {
      if (!tables.has(m[1])) tables.set(m[1], new Set());
      tables.get(m[1]).add(c[1]);
    }
  }

  // Views and RPCs return shapes this parser cannot see; queries against them
  // are skipped rather than guessed at.
  const views = new Set();
  const v = /CREATE (?:OR REPLACE )?VIEW (?:public\.)?(\w+)/gi;
  for (let m; (m = v.exec(sql));) views.add(m[1]);

  return { tables, views };
}

function sourceFiles(dir, out = []) {
  for (const e of readdirSync(dir)) {
    const p = join(dir, e);
    if (statSync(p).isDirectory()) { if (e !== 'node_modules' && e !== '__tests__') sourceFiles(p, out); }
    else if (/\.(jsx?|ts x?)$/.test(e) || e.endsWith('.jsx') || e.endsWith('.js')) out.push(p);
  }
  return out;
}

/** `.from('t')...select('a, b, rel!inner(c)')` -> { table, columns } */
function selects(src) {
  const out = [];
  const re = /\.from\(\s*['"](\w+)['"]\s*\)([\s\S]{0,400}?)\.select\(\s*(['"`])([\s\S]*?)\3/g;
  for (let m; (m = re.exec(src));) {
    const [table, between, , body] = [m[1], m[2], m[3], m[4]];
    if (between.includes('.from(')) continue;          // a different chain
    if (body.includes('${')) continue;                  // built at runtime
    const cols = [];
    let depth = 0, cur = '';
    for (const ch of body) {
      if (ch === '(') { depth++; cur = ''; continue; }  // drop embedded relations
      if (ch === ')') { depth--; continue; }
      if (ch === ',' && depth === 0) { if (cur.trim()) cols.push(cur.trim()); cur = ''; continue; }
      if (depth === 0) cur += ch;
    }
    if (cur.trim()) cols.push(cur.trim());
    out.push({
      table,
      columns: cols
        .map((c) => c.split(':').pop().trim())          // alias:col
        .map((c) => c.replace(/!.*$/, '').trim())       // rel!inner
        .filter((c) => c && c !== '*' && !c.includes('.') && /^[a-z_][a-z0-9_]*$/.test(c)),
    });
  }
  return out;
}

describe('PostgREST selects match schema.sql', () => {
  const { tables, views } = schemaColumns();

  it('parses a usable schema', () => {
    expect(tables.size).toBeGreaterThan(15);
    expect([...tables.get('hr_sessions')]).toContain('in_zone_sec');
    // The column at the heart of C54 — asserted absent, so that if a migration
    // ever adds it this test fails loudly rather than the guard going quiet.
    expect(tables.get('hr_sessions').has('duration_sec')).toBe(false);
  });

  it('names no column that does not exist', () => {
    const bad = [];
    for (const file of sourceFiles(join(ROOT, 'src'))) {
      const src = readFileSync(file, 'utf8');
      for (const { table, columns } of selects(src)) {
        const known = tables.get(table);
        if (!known || views.has(table)) continue;       // view or RPC: not checkable here
        for (const c of columns) {
          if (!known.has(c)) bad.push(`${file.replace(ROOT + '/', '')}: ${table}.${c}`);
        }
      }
    }
    expect(bad).toEqual([]);
  });
});

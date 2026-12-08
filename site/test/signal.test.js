// Checks for the site's signal core on the shared fixtures: node --test (npm test).
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { bands, bandFor, coverage, evidence, floorGeo, insight, quickResults, readings, sentence, trustAlpha, TRUST, zoneStats } from '../src/lib/signal.js';

const F = new URL('../../contracts/', import.meta.url);
const json = p => JSON.parse(readFileSync(new URL(p, F), 'utf8'));
const profile = json('profiles_v1.json');
const session = json('fixtures/session_demo.json');
const wifi = json('fixtures/result_wifi.json');
const walk = { profile, sessions: [session], results: [wifi], geo: floorGeo(session) };

test('Wi-Fi and mobile scales come from the profile and never mix', () => {
  const w = bands(profile, 'wifi:x'), c = bands(profile, 'cell:Jio');
  assert.equal(w.list[0].min, profile.wifi_rssi.excellent);
  assert.equal(c.list[0].min, profile.nr_ss_rsrp.excellent);
  assert.equal(bandFor(profile.wifi_rssi.good, w).name, 'Good');
  assert.equal(bandFor(-200, c).name, 'Limited or none');
});

test('trust is solid where measured and faint far away', () => {
  assert.equal(trustAlpha(0), 1);
  assert.equal(trustAlpha(TRUST.estimatedM + 1), TRUST.faint);
  const mid = trustAlpha((TRUST.measuredM + TRUST.estimatedM) / 2);
  assert.ok(mid > TRUST.faint && mid < 1);
});

test('readings sit on the walk and coverage adds up', () => {
  const r = readings(session, wifi.target);
  assert.ok(r.length > 0 && r.every(p => Number.isFinite(p.x) && Number.isFinite(p.v)));
  const c = coverage(walk, wifi);
  assert.equal(Math.round(c.split.reduce((s, x) => s + x.frac, 0) * 100), 100);
  assert.ok(c.surveyedM2 > 0 && c.good >= 0 && c.good <= 100);
});

test('zones get stats, a cause, a next step and an evidence meter', () => {
  const z = wifi.zones[0], s = zoneStats(wifi, z), [cause, next] = insight(z, wifi.target), ev = evidence(profile, z);
  assert.ok(s.areaM2 > 0 && s.median < profile.wifi_rssi.fair);
  assert.match(cause, /coverage/i); assert.ok(next.length > 20);
  assert.equal(ev.steps.length, 3);
  assert.equal(ev.steps[2].ok, false, 'one walk never counts as repeated');
});

test('quick maps never call an outage from one walk', () => {
  const rs = quickResults([session], profile);
  assert.ok(rs.length >= 2);
  rs.forEach(r => r.cells.forEach(c => assert.notEqual(c.class, 'OUTAGE')));
  rs.forEach(r => r.cells.filter(c => c.n_spots === 0).forEach(c => assert.equal(c.class, 'INSUFFICIENT')));
});

test('backend reasons end with exactly one full stop', () => {
  assert.equal(sentence('Value shown is interpolated.'), 'Value shown is interpolated.');
  assert.equal(sentence('no stop'), 'no stop.');
});

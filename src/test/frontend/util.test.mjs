import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  fmtAgo, fmtBytes, fmtDuration, platformLabel, slug, splitList, statusBadge,
} from '../../main/frontend/util.mjs';

test('fmtBytes scales units', () => {
  assert.equal(fmtBytes(0), '0 B');
  assert.equal(fmtBytes(1023), '1023 B');
  assert.equal(fmtBytes(1536), '1.5 KB');
  assert.equal(fmtBytes(5 * 1024 * 1024), '5.0 MB');
  assert.equal(fmtBytes(250 * 1024 * 1024), '250 MB');
  assert.equal(fmtBytes(3 * 1024 ** 3), '3.0 GB');
});

test('fmtAgo gives short relative phrases', () => {
  const now = Date.parse('2026-01-10T12:00:00Z');
  assert.equal(fmtAgo('2026-01-10T11:59:50Z', now), 'just now');
  assert.equal(fmtAgo('2026-01-10T11:30:00Z', now), '30 min ago');
  assert.equal(fmtAgo('2026-01-10T09:00:00Z', now), '3 h ago');
  assert.equal(fmtAgo('2026-01-07T12:00:00Z', now), '3 d ago');
  assert.equal(fmtAgo(null, now), '–');
  assert.equal(fmtAgo('nonsense', now), '–');
});

test('fmtDuration picks a readable unit', () => {
  assert.equal(fmtDuration(null), '–');
  assert.equal(fmtDuration(30), '30 s');
  assert.equal(fmtDuration(600), '10 min');
  assert.equal(fmtDuration(7200), '2.0 h');
  assert.equal(fmtDuration(172800), '2.0 d');
});

test('platformLabel shows wildcards', () => {
  assert.equal(platformLabel('linux', 'amd64'), 'linux/amd64');
  assert.equal(platformLabel('any', 'any'), 'any platform');
  assert.equal(platformLabel('linux', 'any'), 'linux/*');
});

test('splitList trims and drops empties', () => {
  assert.deepEqual(splitList(' mvn, , apache-maven\nmaven '), ['mvn', 'apache-maven', 'maven']);
  assert.deepEqual(splitList(''), []);
  assert.deepEqual(splitList(null), []);
});

test('slug matches the server-side normalisation', () => {
  assert.equal(slug('Apache Maven'), 'apache-maven');
  assert.equal(slug('  Python_3.12 '), 'python-3.12');
  assert.equal(slug('--x--'), 'x');
});

test('statusBadge maps states to colours', () => {
  assert.equal(statusBadge('APPROVED'), 'badge-good');
  assert.equal(statusBadge('PENDING'), 'badge-warn');
  assert.equal(statusBadge('REJECTED'), 'badge-bad');
  assert.equal(statusBadge('whatever'), 'badge');
});

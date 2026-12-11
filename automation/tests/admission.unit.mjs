import { test } from 'node:test';
import assert from 'node:assert/strict';
import { Admission, SessionGate } from '../dist/admission.js';

test('capacity includes in-flight startup and releases exactly once', () => {
  const pool = new Admission(2);
  const a = pool.acquire(), b = pool.acquire();
  assert.ok(a && b); assert.equal(pool.acquire(), undefined);
  a(); a(); const c = pool.acquire(); assert.ok(c); assert.equal(pool.acquire(), undefined);
  b(); c(); assert.ok(pool.acquire());
});
test('invalid limits fail closed', () => {
  for (const limit of [0, -1, NaN, Infinity, 1.5, 65]) assert.throws(() => new Admission(limit));
});
test('mutations of the same session are exclusive, other sessions remain independent', () => {
  const gate = new SessionGate();
  const a = gate.acquire('session-a'), b = gate.acquire('session-b');
  assert.ok(a && b); assert.equal(gate.acquire('session-a'), undefined);
  a(); const c = gate.acquire('session-a'); assert.ok(c); a();
  assert.equal(gate.acquire('session-a'), undefined); c(); b();
});

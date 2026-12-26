import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { evaluate, validate, waveShape, sampleWave } from '../lib/character.js';

const parity = JSON.parse(readFileSync(new URL('./fixtures/parity.json', import.meta.url), 'utf8'));
const near = (a, b, msg) => assert.ok(Math.abs(a - b) < 1e-9, `${msg}: ${a} != ${b}`);

test('wave shapes hit their known points', () => {
  near(waveShape('sin', 0.25), 1, 'sin quarter');
  near(waveShape('sin', 1.75), -1, 'sin wraps');
  near(waveShape('triangle', 0), -1, 'triangle start');
  near(waveShape('triangle', 0.5), 1, 'triangle middle');
  assert.equal(waveShape('square', 0.2), 1);
  assert.equal(waveShape('square', 0.7), -1);
  near(waveShape('saw', 0.75), 0.5, 'saw');
  near(waveShape('pulse', 0.05, 0.1), 1, 'pulse peak');
  assert.equal(waveShape('pulse', 0.5, 0.1), 0);
  near(waveShape('sin', -0.25), -1, 'negative time');
});

test('a wave on scale or opacity is centred on 1, elsewhere on 0', () => {
  near(sampleWave({ prop: 'scale', period: 4, amp: 0.05 }, 1), 1.05, 'scale');
  near(sampleWave({ prop: 'y', period: 4, amp: 3 }, 1), 3, 'y');
  near(sampleWave({ prop: 'y', period: 4, amp: 3, offset: 10 }, 1), 13, 'offset');
});

test('a wave can follow the voice level', () => {
  const w = { prop: 'y', period: 4, amp: 10, by: 'level' };
  near(sampleWave(w, 1, 0), 0, 'silent');
  near(sampleWave(w, 1, 0.5), 5, 'half');
  near(sampleWave({ ...w, by: 'inverseLevel' }, 1, 0.25), 7.5, 'inverse');
});

test('waves add to positions and multiply into scale', () => {
  assert.deepEqual(validate(parity).errors, []);
  const at0 = evaluate(parity, 'idle', 0).get('rig');
  near(at0.y, 50, 'bob starts at rest');
  near(at0.scaleX, 1.03, 'breath at a quarter phase');
  const at = evaluate(parity, 'idle', 0.6).get('rig');
  near(at.y, 53, 'bob peaks a quarter period in');
});

test('bad waves are rejected', () => {
  const bad = structuredClone(parity);
  bad.states.idle.waves.push({ layer: 'rig', prop: 'fill', period: 1 });
  bad.states.idle.waves.push({ layer: 'rig', prop: 'y', period: 0 });
  bad.states.idle.waves.push({ layer: 'rig', prop: 'y', period: 1, shape: 'zigzag' });
  bad.states.idle.waves.push({ layer: 'nope', prop: 'y', period: 1 });
  const paths = validate(bad).errors.map((e) => e.path);
  for (const i of [4, 5, 6, 7]) assert.ok(paths.some((p) => p.startsWith(`/states/idle/waves/${i}`)), `wave ${i} flagged: ${paths}`);
});

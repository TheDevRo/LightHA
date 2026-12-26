import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import {
  validate, evaluate, resolveState, parseColor, lerpColor, colorToHex, ease, parsePathSubset, readZip, mixResolved,
} from '../lib/character.js';

const examplesDir = path.join(path.dirname(fileURLToPath(import.meta.url)), '..', 'examples');

function minimal(extra = {}) {
  return {
    format: 'lightha-character',
    version: 1,
    name: 'Test',
    canvas: { width: 100, height: 100 },
    palette: { body: '#102030', light: '#ffffff' },
    layers: [
      { id: 'box', type: 'rect', w: 10, h: 10, fill: '@body' },
      { id: 'dot', type: 'circle', cx: 5, cy: 5, r: 2, fill: '@light' },
    ],
    states: { idle: {}, error: {} },
    ...extra,
  };
}

const errorPaths = (r) => r.errors.map((e) => e.path);
const near = (a, b, eps = 1e-9) => assert.ok(Math.abs(a - b) < eps, `${a} != ${b}`);

// ------------------------------------------------------------- examples

test('every example validates with 0 errors', () => {
  const names = readdirSync(examplesDir).filter((f) => f.endsWith('.json'));
  assert.ok(names.length >= 3);
  for (const name of names) {
    const r = validate(JSON.parse(readFileSync(path.join(examplesDir, name), 'utf8')));
    assert.deepEqual(r.errors, [], name);
  }
});

test('the minimal test character is valid', () => {
  const r = validate(minimal());
  assert.deepEqual(r.errors, []);
  assert.deepEqual(r.warnings, []);
});

// --------------------------------------------------------------- colors

test('colors: #rrggbb, #rrggbbaa and @slot parse', () => {
  assert.deepEqual(parseColor('#ff8000'), { r: 255, g: 128, b: 0, a: 1 });
  near(parseColor('#ff800080').a, 128 / 255);
  assert.deepEqual(parseColor('@body', { body: '#010203' }), { r: 1, g: 2, b: 3, a: 1 });
  assert.equal(parseColor('@nope', { body: '#010203' }), null);
});

test('colors: #rgb is a validation error', () => {
  const c = minimal();
  c.layers[0].fill = '#f80';
  assert.deepEqual(errorPaths(validate(c)), ['/layers/0/fill']);
  assert.equal(parseColor('#f80'), null);
});

test('colors: an unknown slot is a validation error', () => {
  const c = minimal();
  c.layers[0].fill = '@missing';
  const r = validate(c);
  assert.deepEqual(errorPaths(r), ['/layers/0/fill']);
  assert.match(r.errors[0].message, /missing/);
});

test('colors: lerp and hex output', () => {
  const mid = lerpColor(parseColor('#000000'), parseColor('#ff0000'), 0.5);
  assert.equal(colorToHex(mid), '#800000');
  assert.equal(colorToHex({ r: 1, g: 2, b: 3, a: 0.5 }), '#01020380');
});

// --------------------------------------------------------------- easing

test('easing: endpoints are 0 and 1 for every ease', () => {
  for (const name of ['linear', 'in', 'out', 'inOut', 'step']) {
    assert.equal(ease(name, 0), 0, name);
    assert.equal(ease(name, 1), 1, name);
  }
});

test('easing: step holds until the end, others are monotonic', () => {
  assert.equal(ease('step', 0.99), 0);
  for (const name of ['linear', 'in', 'out', 'inOut']) {
    let last = -1;
    for (let i = 0; i <= 20; i++) {
      const v = ease(name, i / 20);
      assert.ok(v >= last, name);
      last = v;
    }
  }
  near(ease('inOut', 0.5), 0.5);
});

// ---------------------------------------------------------------- tracks

function withTrack(track, layerExtra = {}) {
  const c = minimal();
  Object.assign(c.layers[0], layerExtra);
  c.states.idle = { tracks: [{ layer: 'box', ...track }] };
  return c;
}

test('tracks: linear interpolation between keys', () => {
  const c = withTrack({ prop: 'x', keys: [[0, 0], [2, 10]], ease: 'linear', loop: false });
  assert.deepEqual(errorPaths(validate(c)), []);
  near(evaluate(c, 'idle', 0).get('box').x, 0);
  near(evaluate(c, 'idle', 1).get('box').x, 5);
  near(evaluate(c, 'idle', 2).get('box').x, 10);
  near(evaluate(c, 'idle', 99).get('box').x, 10); // holds the last key
});

test('tracks: loop wraps over the last key time', () => {
  const c = withTrack({ prop: 'x', keys: [[0, 0], [2, 10]], ease: 'linear', loop: true });
  near(evaluate(c, 'idle', 3).get('box').x, 5);
  near(evaluate(c, 'idle', 4.5).get('box').x, 2.5);
});

test('tracks: the default ease is inOut', () => {
  const c = withTrack({ prop: 'x', keys: [[0, 0], [1, 8]], loop: false });
  near(evaluate(c, 'idle', 0.25).get('box').x, 8 * ease('inOut', 0.25));
});

test('tracks: step ease holds the earlier value', () => {
  const c = withTrack({ prop: 'x', keys: [[0, 1], [1, 5]], ease: 'step', loop: false });
  assert.equal(evaluate(c, 'idle', 0.9).get('box').x, 1);
  assert.equal(evaluate(c, 'idle', 1).get('box').x, 5);
});

test('tracks: colors interpolate in RGB and follow palette overrides', () => {
  const c = withTrack({ prop: 'fill', keys: [[0, '#000000'], [1, '#ff0000']], ease: 'linear', loop: false });
  assert.equal(evaluate(c, 'idle', 0.5).get('box').fill, '#800000');
  const slots = withTrack({ prop: 'fill', keys: [[0, '@body'], [1, '@light']], ease: 'linear', loop: false });
  assert.equal(evaluate(slots, 'idle', 0).get('box').fill, '#102030');
  const recolored = evaluate(slots, 'idle', 0, { level: 0 }, { body: '#ff0000', light: '#00ff00' });
  assert.equal(recolored.get('box').fill, '#ff0000');
});

test('tracks: frame is stepped and whole', () => {
  const c = minimal();
  c.layers.push({ id: 'sprite', type: 'pixels', colors: { X: '#000000' }, frames: [['X'], ['X'], ['X']] });
  c.states.idle = { tracks: [{ layer: 'sprite', prop: 'frame', keys: [[0, 0], [1, 2]], loop: false }] };
  assert.deepEqual(errorPaths(validate(c)), []);
  assert.equal(evaluate(c, 'idle', 0.99).get('sprite').frame, 0);
  assert.equal(evaluate(c, 'idle', 1).get('sprite').frame, 2);
});

test('tracks: out-of-order keys are an error', () => {
  const c = withTrack({ prop: 'x', keys: [[1, 0], [0.5, 1]] });
  assert.deepEqual(errorPaths(validate(c)), ['/states/idle/tracks/0/keys/1']);
});

test('tracks: scale sets both axes', () => {
  const c = withTrack({ prop: 'scale', keys: [[0, 2], [1, 2]] });
  const p = evaluate(c, 'idle', 0.5).get('box');
  assert.equal(p.scaleX, 2);
  assert.equal(p.scaleY, 2);
});

// ----------------------------------------------------------------- binds

function withBind(bind, layerExtra = {}, track = null) {
  const c = minimal();
  Object.assign(c.layers[0], layerExtra);
  c.states.idle = { bind: [{ layer: 'box', input: 'level', ...bind }] };
  if (track) c.states.idle.tracks = [{ layer: 'box', ...track }];
  return c;
}

test('bind: maps linearly and clamps', () => {
  const c = withBind({ prop: 'opacity', from: [0, 1], to: [0.2, 1] }, { opacity: 1 });
  assert.deepEqual(errorPaths(validate(c)), []);
  near(evaluate(c, 'idle', 0, { level: 0 }).get('box').opacity, 0.2);
  near(evaluate(c, 'idle', 0, { level: 0.5 }).get('box').opacity, 0.6);
  near(evaluate(c, 'idle', 0, { level: 5 }).get('box').opacity, 1);
  near(evaluate(c, 'idle', 0, { level: -3 }).get('box').opacity, 0.2);
});

test('bind: clamp false extrapolates, time input uses state time', () => {
  const c = withBind({ prop: 'x', from: [0, 1], to: [0, 10], clamp: false });
  near(evaluate(c, 'idle', 0, { level: 2 }).get('box').x, 20);
  const t = withBind({ prop: 'x', input: 'time', from: [0, 2], to: [0, 4] });
  near(evaluate(t, 'idle', 1).get('box').x, 2);
  near(evaluate(t, 'idle', 10).get('box').x, 4);
});

test('bind: x/y/rotate add to the track value', () => {
  const c = withBind({ prop: 'x', from: [0, 1], to: [0, 10] }, { x: 3 }, { prop: 'x', keys: [[0, 5], [1, 5]] });
  near(evaluate(c, 'idle', 0, { level: 0.5 }).get('box').x, 10); // 5 from the track + 5 from the bind
});

test('bind: scale and opacity multiply the track value', () => {
  const c = withBind({ prop: 'scaleY', from: [0, 1], to: [1, 3] }, {}, { prop: 'scaleY', keys: [[0, 2], [1, 2]] });
  near(evaluate(c, 'idle', 0, { level: 1 }).get('box').scaleY, 6);
  const o = withBind({ prop: 'opacity', from: [0, 1], to: [1, 0.5] }, { opacity: 0.8 });
  near(evaluate(o, 'idle', 0, { level: 1 }).get('box').opacity, 0.4);
});

test('bind: other props are replaced', () => {
  const c = withBind({ prop: 'w', from: [0, 1], to: [10, 50] });
  near(evaluate(c, 'idle', 0, { level: 0.5 }).get('box').w, 30);
});

test('bind: unknown input and unbindable prop are errors', () => {
  assert.deepEqual(errorPaths(validate(withBind({ prop: 'x', input: 'mic', from: [0, 1], to: [0, 1] }))), ['/states/idle/bind/0/input']);
  assert.deepEqual(errorPaths(validate(withBind({ prop: 'fill', from: [0, 1], to: [0, 1] }))), ['/states/idle/bind/0/prop']);
});

// ---------------------------------------------------------------- states

test('set applies, and a state only changes what it lists', () => {
  const c = minimal();
  c.states.error = { set: { box: { fill: '@light' } } };
  assert.equal(evaluate(c, 'error', 0).get('box').fill, '#ffffff');
  assert.equal(evaluate(c, 'idle', 0).get('box').fill, '#102030');
  assert.equal(evaluate(c, 'error', 0).get('dot').fill, '#ffffff');
});

test('state fallback chain', () => {
  const c = minimal();
  c.states = { idle: {} };
  for (const name of ['listening', 'thinking', 'speaking', 'error']) assert.equal(resolveState(c, name), 'idle');
  c.states.listening = {};
  assert.equal(resolveState(c, 'speaking'), 'listening');
  assert.equal(resolveState(c, 'thinking'), 'idle');
  c.states.speaking = {};
  assert.equal(resolveState(c, 'speaking'), 'speaking');
  assert.equal(resolveState(c, 'nonsense'), 'idle');
});

test('evaluate resolves nested layers and groups', () => {
  const c = minimal();
  c.layers = [{ id: 'g', type: 'group', scale: [2, 3], children: [{ id: 'inner', type: 'rect', w: 4, h: 6 }] }];
  const out = evaluate(c, 'idle', 0);
  assert.deepEqual([...out.keys()], ['g', 'inner']);
  assert.equal(out.get('g').scaleY, 3);
  assert.deepEqual(out.get('inner').pivot, [2, 3]); // default pivot is the shape's center
});

test('mixResolved blends numbers and colors', () => {
  const c = minimal();
  c.states.error = { set: { box: { fill: '#000000', x: 10 } } };
  const a = evaluate(c, 'idle', 0);
  const b = evaluate(c, 'error', 0);
  const mid = mixResolved(a, b, 0.5).get('box');
  assert.equal(mid.x, 5);
  assert.equal(mid.fill, '#081018');
});

// ---------------------------------------------------------------- limits

test('limits: too many layers is an error, many layers a warning', () => {
  const c = minimal();
  c.layers = Array.from({ length: 301 }, (_, i) => ({ id: `l${i}`, type: 'circle', cx: 1, cy: 1, r: 1 }));
  assert.ok(validate(c).errors.some((e) => /too many layers/.test(e.message)));
  c.layers.length = 200;
  const r = validate(c);
  assert.deepEqual(r.errors, []);
  assert.ok(r.warnings.some((w) => /slow on older tablets/.test(w.message)));
});

test('limits: nested layers count and depth is capped', () => {
  const c = minimal();
  let layer = { id: 'leaf', type: 'circle', cx: 1, cy: 1, r: 1 };
  for (let i = 0; i < 9; i++) layer = { id: `g${i}`, type: 'group', children: [layer] };
  c.layers = [layer];
  assert.ok(validate(c).errors.some((e) => /nested too deep/.test(e.message)));
});

test('limits: bad image src values are errors', () => {
  for (const src of ['../x.png', 'https://example.com/x.png', '/etc/x.png', 'a\\b.png', 'img/../../x.png', 'x.gif', 'data:image/png;base64,AAAA']) {
    const c = minimal({ assets: { a: { src } } });
    assert.deepEqual(errorPaths(validate(c)), ['/assets/a/src'], src);
  }
  assert.deepEqual(validate(minimal({ assets: { a: { src: 'art/pip.png' } } })).errors, []);
});

test('limits: asset files are checked against known sizes', () => {
  const c = minimal({ assets: { a: { src: 'a.png', frameWidth: 4, frameHeight: 4 } } });
  assert.deepEqual(validate(c, { 'a.png': { width: 8, height: 8, bytes: 100 } }).errors, []);
  assert.deepEqual(errorPaths(validate(c, {})), ['/assets/a/src']);
  assert.deepEqual(errorPaths(validate(c, { 'a.png': { width: 4096, height: 8, bytes: 100 } })), ['/assets/a/src']);
  assert.deepEqual(errorPaths(validate(c, { 'a.png': { width: 8, height: 8, bytes: 5 * 1024 * 1024 } })), ['/assets/a/src']);
});

test('limits: unknown layer type is an error', () => {
  const c = minimal();
  c.layers.push({ id: 'x', type: 'blob' });
  assert.deepEqual(errorPaths(validate(c)), ['/layers/2/type']);
});

test('limits: unknown prop and input are errors', () => {
  const c = minimal();
  c.states.idle = { tracks: [{ layer: 'box', prop: 'skew', keys: [[0, 0]] }] };
  assert.deepEqual(errorPaths(validate(c)), ['/states/idle/tracks/0/prop']);
});

test('limits: unknown extra properties are warnings only', () => {
  const c = minimal({ sparkle: true });
  c.layers[0].glow = 3;
  const r = validate(c);
  assert.deepEqual(r.errors, []);
  assert.deepEqual(r.warnings.map((w) => w.path).sort(), ['/layers/0/glow', '/sparkle']);
});

test('limits: tracks and keys per track', () => {
  const c = minimal();
  c.states.idle = { tracks: Array.from({ length: 201 }, () => ({ layer: 'box', prop: 'x', keys: [[0, 0]] })) };
  assert.ok(validate(c).errors.some((e) => /too many tracks/.test(e.message)));
  c.states.idle = { tracks: [{ layer: 'box', prop: 'x', keys: Array.from({ length: 65 }, (_, i) => [i, 0]) }] };
  assert.ok(validate(c).errors.some((e) => /too many keys/.test(e.message)));
});

test('limits: canvas size, duplicate ids, missing idle', () => {
  const c = minimal();
  c.canvas.width = 8;
  c.layers[1].id = 'box';
  delete c.states.idle;
  assert.deepEqual(errorPaths(validate(c)).sort(), ['/canvas/width', '/layers/1/id', '/states/idle']);
});

test('limits: path data subset and length', () => {
  const c = minimal();
  c.layers.push({ id: 'p', type: 'path', d: 'M0 0 S 1 1 2 2' });
  assert.deepEqual(errorPaths(validate(c)), ['/layers/2/d']);
  c.layers[2].d = 'M0 0 L' + ' 1 1'.repeat(6000);
  assert.ok(validate(c).errors.some((e) => /longer than 20000/.test(e.message)));
  c.layers[2].d = 'M0 0 L10 0 l0 10 H0 v-5 C1 1 2 2 3 3 Q1 1 2 2 A5 5 0 0 1 9 9 Z';
  assert.deepEqual(validate(c).errors, []);
});

test('parsePathSubset: commands, implicit repeats and bad input', () => {
  const ok = parsePathSubset('M0 0 10 10 20 0z');
  assert.ok(ok.ok);
  assert.deepEqual(ok.commands.map((c) => c.cmd), ['M', 'L', 'L', 'z']);
  assert.equal(parsePathSubset('L0 0').ok, false);
  assert.equal(parsePathSubset('M0').ok, false);
  assert.equal(parsePathSubset('M0 0 A1 1 0 2 0 5 5').ok, false);
  assert.equal(parsePathSubset('M0 0 <script>').ok, false);
});

test('pixels: grids need colors, equal rows and a size limit', () => {
  const c = minimal();
  c.layers.push({ id: 'px', type: 'pixels', colors: { X: '#000000' }, grid: ['XX.', 'X?.'] });
  assert.deepEqual(errorPaths(validate(c)), ['/layers/2/grid']);
  c.layers[2].grid = ['XX.', 'X.'];
  assert.ok(validate(c).errors.some((e) => /same length/.test(e.message)));
  c.layers[2].grid = Array(257).fill('X');
  assert.ok(validate(c).errors.some((e) => /too big/.test(e.message)));
  c.layers[2].grid = ['X'];
  c.layers[2].colors = { XX: '#000000' };
  assert.ok(validate(c).errors.some((e) => /single character/.test(e.message)));
});

test('warnings: no error state, unused slot, never-visible layer', () => {
  const c = minimal();
  delete c.states.error;
  c.palette.spare = '#123456';
  c.layers[1].visible = false;
  const w = validate(c).warnings.map((x) => x.path).sort();
  assert.deepEqual(w, ['/layers/1', '/palette/spare', '/states/error']);
  c.states.idle = { set: { dot: { visible: true } } };
  assert.ok(!validate(c).warnings.some((x) => x.path === '/layers/1'));
});

// ------------------------------------------------------------------- zip

let crcTable;
function crc32(bytes) {
  if (!crcTable) {
    crcTable = Array.from({ length: 256 }, (_, n) => {
      let c = n;
      for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
      return c >>> 0;
    });
  }
  let crc = 0xffffffff;
  for (const b of bytes) crc = crcTable[(crc ^ b) & 0xff] ^ (crc >>> 8);
  return (crc ^ 0xffffffff) >>> 0;
}

async function deflate(bytes) {
  const stream = new CompressionStream('deflate-raw');
  const writer = stream.writable.getWriter();
  writer.write(bytes);
  writer.close();
  return new Uint8Array(await new Response(stream.readable).arrayBuffer());
}

/** Minimal zip writer. entries: [{name, data, deflated?, flags?}] */
async function makeZip(entries) {
  const parts = [];
  const central = [];
  let offset = 0;
  const le = (n, bytes) => Array.from({ length: bytes }, (_, i) => Math.floor(n / 2 ** (8 * i)) & 0xff);
  const enc = new TextEncoder();
  for (const e of entries) {
    const name = enc.encode(e.name);
    const stored = e.deflated ? await deflate(e.data) : e.data;
    const method = e.deflated ? 8 : 0;
    const crc = crc32(e.data);
    const flags = e.flags ?? 0;
    const local = Uint8Array.from([
      ...le(0x04034b50, 4), ...le(20, 2), ...le(flags, 2), ...le(method, 2), ...le(0, 4),
      ...le(crc, 4), ...le(stored.length, 4), ...le(e.data.length, 4), ...le(name.length, 2), ...le(0, 2), ...name,
    ]);
    central.push(Uint8Array.from([
      ...le(0x02014b50, 4), ...le(20, 2), ...le(20, 2), ...le(flags, 2), ...le(method, 2), ...le(0, 4),
      ...le(crc, 4), ...le(stored.length, 4), ...le(e.data.length, 4), ...le(name.length, 2), ...le(0, 2), ...le(0, 2),
      ...le(0, 2), ...le(0, 2), ...le(0, 4), ...le(offset, 4), ...name,
    ]));
    parts.push(local, stored);
    offset += local.length + stored.length;
  }
  const cdSize = central.reduce((n, c) => n + c.length, 0);
  const end = Uint8Array.from([
    ...le(0x06054b50, 4), ...le(0, 2), ...le(0, 2), ...le(entries.length, 2), ...le(entries.length, 2),
    ...le(cdSize, 4), ...le(offset, 4), ...le(0, 2),
  ]);
  const all = [...parts, ...central, end];
  const out = new Uint8Array(all.reduce((n, p) => n + p.length, 0));
  let at = 0;
  for (const p of all) {
    out.set(p, at);
    at += p.length;
  }
  return out;
}

// A real 1x1 PNG.
const PNG_1X1 = Uint8Array.from(Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==', 'base64'));
const json = (obj) => new TextEncoder().encode(JSON.stringify(obj));

test('zip: reads a STORED archive with a PNG', async () => {
  const c = minimal({ assets: { dot: { src: 'art/dot.png' } } });
  const zip = await makeZip([
    { name: 'character.json', data: json(c) },
    { name: 'art/dot.png', data: PNG_1X1 },
  ]);
  const out = await readZip(zip.buffer);
  assert.equal(out.json.name, 'Test');
  assert.equal(out.files['art/dot.png'].width, 1);
  assert.equal(out.files['art/dot.png'].height, 1);
  assert.deepEqual(validate(out.json, out.files).errors, []);
});

test('zip: reads deflated entries', async () => {
  const big = minimal({ description: 'x'.repeat(5000) });
  const zip = await makeZip([
    { name: 'character.json', data: json(big), deflated: true },
    { name: 'dot.png', data: PNG_1X1, deflated: true },
  ]);
  const out = await readZip(zip);
  assert.equal(out.json.description.length, 5000);
  assert.deepEqual([out.files['dot.png'].width, out.files['dot.png'].height], [1, 1]);
  assert.ok(zip.length < json(big).length);
});

test('zip: rejects unsafe or unsupported archives', async () => {
  const ok = { name: 'character.json', data: json(minimal()) };
  await assert.rejects(readZip(new Uint8Array(40)), /not a zip/);
  await assert.rejects(readZip(await makeZip([{ name: 'other.json', data: json({}) }])), /character.json not found/);
  await assert.rejects(readZip(await makeZip([ok, { name: '../evil.png', data: PNG_1X1 }])), /unsafe/);
  await assert.rejects(readZip(await makeZip([ok, { name: '/abs.png', data: PNG_1X1 }])), /unsafe/);
  await assert.rejects(readZip(await makeZip([{ ...ok, flags: 1 }])), /encrypted/);
  await assert.rejects(readZip(await makeZip([ok, { name: 'bad.png', data: Uint8Array.of(1, 2, 3) }])), /PNG/);
  await assert.rejects(readZip(await makeZip([{ name: 'character.json', data: new TextEncoder().encode('{nope') }])), /not valid JSON/);
});

test('zip: rejects zip64 markers and oversized contents', async () => {
  const zip = await makeZip([{ name: 'character.json', data: json(minimal()) }]);
  const zip64 = zip.slice();
  const view = new DataView(zip64.buffer);
  view.setUint16(zip64.length - 22 + 10, 0xffff, true); // entry count placeholder used by zip64
  await assert.rejects(readZip(zip64), /zip64/);

  const huge = new Uint8Array(1024 * 1024 + 1).fill(32);
  await assert.rejects(readZip(await makeZip([{ name: 'character.json', data: huge, deflated: true }])), /larger than 1 MB/);
  await assert.rejects(readZip(new Uint8Array(8 * 1024 * 1024 + 1)), /8 MB/);
});

test('zip: a checksum mismatch is rejected', async () => {
  const zip = await makeZip([{ name: 'character.json', data: json(minimal()) }]);
  const at = zip.indexOf(123); // first '{' of the stored JSON
  zip[at] = 32;
  await assert.rejects(readZip(zip), /checksum/);
});

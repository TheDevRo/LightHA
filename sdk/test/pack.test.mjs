import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, writeFileSync, readFileSync, readdirSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { inflateSync } from 'node:zlib';
import { validate, readZip, readPngSize } from '../lib/character.js';
import { packFolder, readFolder, buildZip, crc32 } from '../tools/pack.mjs';
import { encodePng, drawSheet, SHEET } from '../tools/make-example-sheet.mjs';

const examplesDir = path.join(path.dirname(fileURLToPath(import.meta.url)), '..', 'examples');

function folder(files) {
  const dir = mkdtempSync(path.join(tmpdir(), 'lhchar-'));
  for (const [name, data] of Object.entries(files)) {
    mkdirSync(path.dirname(path.join(dir, name)), { recursive: true });
    writeFileSync(path.join(dir, name), data);
  }
  return dir;
}

const png = (w, h) => encodePng(w, h, new Uint8Array(w * h * 4).fill(200));

const character = (extra = {}) => ({
  format: 'lightha-character',
  version: 1,
  name: 'Packed',
  canvas: { width: 64, height: 64 },
  assets: { sheet: { src: 'art/sheet.png', frameWidth: 16, frameHeight: 16 } },
  layers: [{ id: 'art', type: 'image', asset: 'sheet', w: 64, h: 64 }],
  states: { idle: {}, error: {} },
  ...extra,
});

test('the PNG writer makes a PNG that readPngSize reads', () => {
  const bytes = png(37, 21);
  assert.deepEqual(readPngSize(bytes), { width: 37, height: 21 });
  const sheet = drawSheet();
  assert.equal(sheet.width, SHEET.cols * SHEET.frame);
  assert.equal(sheet.height, SHEET.rows * SHEET.frame);
  assert.deepEqual(readPngSize(encodePng(sheet.width, sheet.height, sheet.rgba)), { width: 192, height: 240 });
});

test('crc32 matches the known check value', () => {
  assert.equal(crc32(new TextEncoder().encode('123456789')), 0xcbf43926);
});

test('packing a folder round-trips through readZip', async () => {
  const json = character();
  const sheet = png(64, 64);
  const dir = folder({ 'character.json': JSON.stringify(json), 'art/sheet.png': sheet, 'notes.txt': 'not packed' });
  try {
    const { errors, zip } = packFolder(dir);
    assert.deepEqual(errors, []);
    const read = await readZip(zip);
    assert.deepEqual(read.json, json);
    assert.deepEqual(Object.keys(read.files), ['art/sheet.png']);
    assert.deepEqual(Buffer.from(read.files['art/sheet.png'].data), Buffer.from(sheet));
    assert.deepEqual(validate(read.json, read.files).errors, []);
  } finally {
    rmSync(dir, { recursive: true });
  }
});

test('packing refuses a folder with errors', () => {
  const missing = folder({ 'character.json': JSON.stringify(character()) });
  const tooBig = folder({ 'character.json': JSON.stringify(character({ canvas: { width: 5000, height: 64 } })), 'art/sheet.png': png(64, 64) });
  const notPng = folder({ 'character.json': JSON.stringify(character()), 'art/sheet.png': 'hello' });
  const empty = folder({});
  try {
    for (const dir of [missing, tooBig, notPng, empty]) {
      const r = packFolder(dir);
      assert.equal(r.zip, null);
      assert.ok(r.errors.length > 0);
    }
    assert.match(readFolder(missing).errors[0].message, /not in the zip/);
  } finally {
    for (const dir of [missing, tooBig, notPng, empty]) rmSync(dir, { recursive: true });
  }
});

test('buildZip stores what does not shrink and deflates what does', async () => {
  const text = new TextEncoder().encode('{"a":"' + 'x'.repeat(500) + '"}');
  const zip = buildZip({ 'character.json': text });
  assert.ok(zip.length < text.length);
  assert.equal((await readZip(zip)).json.a.length, 500);
});

test('every example validates with 0 errors: json, lhchar and folders', async () => {
  const names = readdirSync(examplesDir, { withFileTypes: true });
  let count = 0;
  for (const entry of names) {
    const file = path.join(examplesDir, entry.name);
    if (entry.isDirectory()) {
      assert.deepEqual(readFolder(file).errors, [], entry.name);
      count++;
    } else if (entry.name.endsWith('.lhchar')) {
      const { json, files } = await readZip(readFileSync(file));
      assert.deepEqual(validate(json, files).errors, [], entry.name);
      count++;
    } else if (entry.name.endsWith('.json')) {
      assert.deepEqual(validate(JSON.parse(readFileSync(file, 'utf8'))).errors, [], entry.name);
      count++;
    }
  }
  assert.ok(count >= 8, `found ${count} examples`);
});

test('the committed sprite-blob.lhchar matches its folder', async () => {
  const dir = path.join(examplesDir, 'sprite-blob');
  const { json, files } = await readZip(readFileSync(path.join(examplesDir, 'sprite-blob.lhchar')));
  assert.deepEqual(json, JSON.parse(readFileSync(path.join(dir, 'character.json'), 'utf8')));
  assert.deepEqual(Buffer.from(files['sheet.png'].data), readFileSync(path.join(dir, 'sheet.png')));
});

test('the committed sheet has the pixels the generator draws', () => {
  const { width, height, rgba } = drawSheet();
  const file = readFileSync(path.join(examplesDir, 'sprite-blob', 'sheet.png'));
  assert.deepEqual(readPngSize(file), { width, height });
  // Compare decoded pixels, not bytes: compressed output may differ between zlib versions.
  const idat = [];
  for (let at = 8; at < file.length; ) {
    const len = file.readUInt32BE(at);
    if (file.toString('latin1', at + 4, at + 8) === 'IDAT') idat.push(file.subarray(at + 8, at + 8 + len));
    at += 12 + len;
  }
  const raw = inflateSync(Buffer.concat(idat));
  const stride = width * 4;
  for (let y = 0; y < height; y++) {
    assert.equal(raw[y * (stride + 1)], 0, 'filter 0');
    assert.ok(Buffer.from(rgba.subarray(y * stride, (y + 1) * stride)).equals(raw.subarray(y * (stride + 1) + 1, (y + 1) * (stride + 1))), `row ${y}`);
  }
});

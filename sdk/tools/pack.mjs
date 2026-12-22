#!/usr/bin/env node
// Usage: node sdk/tools/pack.mjs <folder> [out.lhchar]
// Checks <folder>/character.json and the PNG files it references, then writes a .lhchar (a plain zip)
// holding only character.json and those PNGs. Nothing is written if there is an error.

import { readFileSync, writeFileSync, existsSync, statSync } from 'node:fs';
import { join, basename, resolve } from 'node:path';
import { deflateRawSync } from 'node:zlib';
import { fileURLToPath } from 'node:url';
import { validate, readPngSize } from '../lib/character.js';

let table = null;
export function crc32(bytes) {
  if (!table) {
    table = new Uint32Array(256);
    for (let n = 0; n < 256; n++) {
      let c = n;
      for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
      table[n] = c >>> 0;
    }
  }
  let crc = 0xffffffff;
  for (let i = 0; i < bytes.length; i++) crc = table[(crc ^ bytes[i]) & 0xff] ^ (crc >>> 8);
  return (crc ^ 0xffffffff) >>> 0;
}

/**
 * Reads a character folder. Returns {json, files, data, errors, warnings}: `files` has each referenced
 * PNG's {width, height, bytes} as validate() wants it and `data` maps zip path -> bytes to pack.
 * Problems with the folder itself (no character.json, missing or broken PNG) come back as errors.
 */
export function readFolder(dir) {
  const fail = (message, path = '') => ({ json: null, files: {}, data: {}, errors: [{ path, message }], warnings: [] });
  const jsonPath = join(dir, 'character.json');
  if (!existsSync(jsonPath)) return fail(`no character.json in ${dir}`);
  let json;
  try {
    json = JSON.parse(readFileSync(jsonPath, 'utf8'));
  } catch (e) {
    return fail(`character.json is not valid JSON: ${e.message}`);
  }

  const files = {};
  const data = {};
  const problems = [];
  const assets = json && typeof json === 'object' && json.assets && typeof json.assets === 'object' ? json.assets : {};
  for (const [name, asset] of Object.entries(assets)) {
    const src = asset && asset.src;
    // Unsafe paths are left for validate() to report; never read outside the folder.
    if (typeof src !== 'string' || src.startsWith('/') || src.includes('..') || src.includes('\\') || /^[a-zA-Z][a-zA-Z0-9+.-]*:/.test(src)) continue;
    if (data[src]) continue;
    const file = join(dir, src);
    if (!existsSync(file) || !statSync(file).isFile()) continue; // validate() says "not in the zip"
    const bytes = new Uint8Array(readFileSync(file));
    try {
      const { width, height } = readPngSize(bytes);
      files[src] = { width, height, bytes: bytes.length };
      data[src] = bytes;
    } catch (e) {
      problems.push({ path: `/assets/${name}/src`, message: `${src}: ${e.message}` });
    }
  }
  const result = validate(json, files);
  result.errors.push(...problems);
  return { json, files, data, errors: result.errors, warnings: result.warnings };
}

/** A zip of {name: Uint8Array} entries, smallest of stored or deflated each, with a fixed date so output is repeatable. */
export function buildZip(entries) {
  const enc = new TextEncoder();
  const parts = [];
  const central = [];
  let offset = 0;
  for (const [name, bytes] of Object.entries(entries)) {
    const nameBytes = enc.encode(name);
    const crc = crc32(bytes);
    const deflated = new Uint8Array(deflateRawSync(bytes));
    const useDeflate = deflated.length < bytes.length;
    const body = useDeflate ? deflated : bytes;
    const method = useDeflate ? 8 : 0;

    const local = new DataView(new ArrayBuffer(30));
    local.setUint32(0, 0x04034b50, true);
    local.setUint16(4, 20, true);
    local.setUint16(6, 0x0800, true); // UTF-8 names
    local.setUint16(8, method, true);
    local.setUint16(10, 0, true); // time
    local.setUint16(12, 0x0021, true); // date: 1980-01-01
    local.setUint32(14, crc, true);
    local.setUint32(18, body.length, true);
    local.setUint32(22, bytes.length, true);
    local.setUint16(26, nameBytes.length, true);
    local.setUint16(28, 0, true);
    parts.push(new Uint8Array(local.buffer), nameBytes, body);

    const dir = new DataView(new ArrayBuffer(46));
    dir.setUint32(0, 0x02014b50, true);
    dir.setUint16(4, 20, true);
    dir.setUint16(6, 20, true);
    dir.setUint16(8, 0x0800, true);
    dir.setUint16(10, method, true);
    dir.setUint16(12, 0, true);
    dir.setUint16(14, 0x0021, true);
    dir.setUint32(16, crc, true);
    dir.setUint32(20, body.length, true);
    dir.setUint32(24, bytes.length, true);
    dir.setUint16(28, nameBytes.length, true);
    dir.setUint32(42, offset, true);
    central.push(new Uint8Array(dir.buffer), nameBytes);
    offset += 30 + nameBytes.length + body.length;
  }
  const cdSize = central.reduce((n, p) => n + p.length, 0);
  const end = new DataView(new ArrayBuffer(22));
  end.setUint32(0, 0x06054b50, true);
  end.setUint16(8, Object.keys(entries).length, true);
  end.setUint16(10, Object.keys(entries).length, true);
  end.setUint32(12, cdSize, true);
  end.setUint32(16, offset, true);

  const all = [...parts, ...central, new Uint8Array(end.buffer)];
  const out = new Uint8Array(all.reduce((n, p) => n + p.length, 0));
  let at = 0;
  for (const p of all) {
    out.set(p, at);
    at += p.length;
  }
  return out;
}

/** Packs a folder. Returns {errors, warnings, zip} where zip is null if there were errors. */
export function packFolder(dir) {
  const { data, errors, warnings } = readFolder(dir);
  if (errors.length) return { errors, warnings, zip: null };
  const entries = { 'character.json': new Uint8Array(readFileSync(join(dir, 'character.json'))) };
  for (const [src, bytes] of Object.entries(data)) entries[src] = bytes;
  return { errors, warnings, zip: buildZip(entries) };
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const [dir, out] = process.argv.slice(2);
  if (!dir) {
    console.error('Usage: node sdk/tools/pack.mjs <folder> [out.lhchar]');
    process.exit(2);
  }
  const target = out || `${basename(resolve(dir))}.lhchar`;
  const { errors, warnings, zip } = packFolder(dir);
  for (const e of errors) console.log(`  error   ${e.path || '(file)'}: ${e.message}`);
  for (const w of warnings) console.log(`  warning ${w.path || '(file)'}: ${w.message}`);
  if (!zip) {
    console.log(`not packed: ${errors.length} errors`);
    process.exit(1);
  }
  writeFileSync(target, zip);
  console.log(`packed ${target} (${zip.length} bytes, ${warnings.length} warnings)`);
}

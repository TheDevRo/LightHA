#!/usr/bin/env node
// Usage: node sdk/tools/make-example-sheet.mjs [out.png]
// Draws the sprite sheet of the sprite-blob example: a 4 x 5 grid of 48 x 48 frames, one row per
// state (idle, listening, thinking, speaking, error), a grayscale blob with eyes and a mouth.
// Grayscale on purpose: the character tints it with a palette color. It is also a small,
// dependency-free PNG writer (encodePng) and a reference for the grid layout image prompts ask for.

import { writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { deflateSync } from 'node:zlib';
import { crc32 } from './pack.mjs';

export const SHEET = { cols: 4, rows: 5, frame: 48 };

function chunk(type, data) {
  const out = new Uint8Array(12 + data.length);
  const view = new DataView(out.buffer);
  view.setUint32(0, data.length);
  for (let i = 0; i < 4; i++) out[4 + i] = type.charCodeAt(i);
  out.set(data, 8);
  view.setUint32(8 + data.length, crc32(out.subarray(4, 8 + data.length)));
  return out;
}

/** An 8-bit RGBA PNG (filter 0 on every row) from width * height * 4 bytes. */
export function encodePng(width, height, rgba) {
  const header = new Uint8Array(13);
  const hv = new DataView(header.buffer);
  hv.setUint32(0, width);
  hv.setUint32(4, height);
  header[8] = 8; // bit depth
  header[9] = 6; // RGBA
  const stride = width * 4;
  const raw = new Uint8Array((stride + 1) * height);
  for (let y = 0; y < height; y++) raw.set(rgba.subarray(y * stride, (y + 1) * stride), y * (stride + 1) + 1);
  const parts = [
    new Uint8Array([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
    chunk('IHDR', header),
    chunk('IDAT', new Uint8Array(deflateSync(raw, { level: 9 }))),
    chunk('IEND', new Uint8Array(0)),
  ];
  const out = new Uint8Array(parts.reduce((n, p) => n + p.length, 0));
  let at = 0;
  for (const p of parts) {
    out.set(p, at);
    at += p.length;
  }
  return out;
}

const INK = 40;

// What one frame looks like. Rows are states, columns are steps of that state's motion.
function frameSpec(row, col) {
  const spec = { rx: 17, ry: 15, cy: 29, cx: 24, lean: 0, eyeR: 3, eyeH: 3, look: [0, 0], x: false, mouth: 'smile', mouthH: 0 };
  switch (row) {
    case 0: // idle: breathe, blink on the last frame
      spec.ry = [15, 15.6, 16.2, 15.6][col];
      spec.cy = 29 - (spec.ry - 15);
      if (col === 3) spec.eyeH = 0.6;
      break;
    case 1: // listening: wide eyes, leaning in
      spec.eyeR = 4;
      spec.eyeH = 4;
      spec.lean = [0, 1, 2, 1][col];
      spec.mouth = 'flat';
      break;
    case 2: // thinking: looking up and aside
      spec.look = [[-1, -2], [0, -3], [2, -3], [1, -2]][col];
      spec.mouth = 'flat';
      break;
    case 3: // speaking: mouth closed, small, open, wide
      spec.mouth = col === 0 ? 'smile' : 'open';
      spec.mouthH = [0, 1.6, 3.4, 5.2][col];
      break;
    default: // error: crossed eyes, a frown, a shiver
      spec.x = true;
      spec.mouth = 'frown';
      spec.lean = [-1, 1, -1, 1][col];
  }
  return spec;
}

// Gray value 0..255 and coverage 0..1 at a point, in frame pixels.
function sample(s, px, py) {
  const cx = s.cx + s.lean;
  const dx = (px - cx) / s.rx;
  const dy = (py - s.cy) / s.ry;
  const d = dx * dx + dy * dy;
  if (d > 1) return null;

  const eyeY = s.cy - 4 + s.look[1];
  for (const side of [-1, 1]) {
    const ex = cx + side * 7.5 + s.look[0];
    const ox = px - ex;
    const oy = py - eyeY;
    if (s.x) {
      if (Math.abs(ox) <= 3.5 && Math.abs(oy) <= 3.5 && Math.abs(Math.abs(ox) - Math.abs(oy)) < 0.9) return INK;
    } else if ((ox / s.eyeR) ** 2 + (oy / Math.max(s.eyeH, 0.5)) ** 2 <= 1) {
      return INK;
    }
  }

  const mx = cx;
  const my = s.cy + 7;
  const u = (px - mx) / 6;
  if (Math.abs(u) <= 1) {
    if (s.mouth === 'open' && s.mouthH > 0 && (u * 6 / 5) ** 2 + ((py - my - s.mouthH * 0.4) / s.mouthH) ** 2 <= 1) return INK;
    if (s.mouth === 'smile' && Math.abs(py - (my - 1 + 2.4 * (1 - u * u))) < 0.8) return INK;
    if (s.mouth === 'frown' && Math.abs(py - (my + 2 - 2.4 * (1 - u * u))) < 0.8) return INK;
    if (s.mouth === 'flat' && Math.abs(py - my) < 0.8 && Math.abs(u) < 0.6) return INK;
  }

  if (d > 0.8) return 95; // outline
  return Math.round(255 - 60 * ((py - (s.cy - s.ry)) / (2 * s.ry)) - (px > cx ? 18 : 0)); // shading
}

/** The whole sheet as RGBA bytes ({width, height, rgba}), with 3 x 3 antialiasing. */
export function drawSheet() {
  const { cols, rows, frame } = SHEET;
  const width = cols * frame;
  const height = rows * frame;
  const rgba = new Uint8Array(width * height * 4);
  for (let row = 0; row < rows; row++) {
    for (let col = 0; col < cols; col++) {
      const spec = frameSpec(row, col);
      for (let y = 0; y < frame; y++) {
        for (let x = 0; x < frame; x++) {
          let sum = 0;
          let hits = 0;
          for (let sy = 0; sy < 3; sy++) {
            for (let sx = 0; sx < 3; sx++) {
              const g = sample(spec, x + (sx + 0.5) / 3, y + (sy + 0.5) / 3);
              if (g !== null) {
                sum += g;
                hits++;
              }
            }
          }
          const at = ((row * frame + y) * width + col * frame + x) * 4;
          if (hits) {
            const g = Math.round(sum / hits);
            rgba[at] = rgba[at + 1] = rgba[at + 2] = g;
            rgba[at + 3] = Math.round((hits / 9) * 255);
          }
        }
      }
    }
  }
  return { width, height, rgba };
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const here = dirname(fileURLToPath(import.meta.url));
  const out = process.argv[2] || join(here, '..', 'examples', 'sprite-blob', 'sheet.png');
  const { width, height, rgba } = drawSheet();
  const png = encodePng(width, height, rgba);
  writeFileSync(out, png);
  console.log(`wrote ${out}: ${width}x${height}, ${SHEET.cols} columns x ${SHEET.rows} rows of ${SHEET.frame}px frames, ${png.length} bytes`);
}

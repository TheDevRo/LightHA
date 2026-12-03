#!/usr/bin/env node
// Usage: node sdk/tools/validate.mjs <character.json|character.lhchar|file.zip> [more files]
// Prints errors and warnings with their JSON paths. Exit code 1 if any file has an error.

import { readFile } from 'node:fs/promises';
import { validate, readZip } from '../lib/character.js';

async function load(file) {
  const data = await readFile(file);
  if (/\.(zip|lhchar)$/i.test(file)) return readZip(data);
  let json;
  try {
    json = JSON.parse(data.toString('utf8'));
  } catch (e) {
    throw new Error(`not valid JSON: ${e.message}`);
  }
  return { json, files: undefined };
}

async function check(file) {
  let result;
  try {
    const { json, files } = await load(file);
    result = validate(json, files);
    if (!files && json && typeof json === 'object' && json.assets && Object.keys(json.assets).length) {
      result.warnings.push({ path: '/assets', message: 'image files are not checked in a bare .json; pack it as a .lhchar zip' });
    }
  } catch (e) {
    result = { errors: [{ path: '', message: e.message }], warnings: [] };
  }

  const { errors, warnings } = result;
  for (const e of errors) console.log(`  error   ${e.path || '(file)'}: ${e.message}`);
  for (const w of warnings) console.log(`  warning ${w.path || '(file)'}: ${w.message}`);
  console.log(`${file}: ${errors.length ? 'FAILED' : 'OK'} (${errors.length} errors, ${warnings.length} warnings)`);
  return errors.length === 0;
}

const files = process.argv.slice(2);
if (files.length === 0) {
  console.error('Usage: node sdk/tools/validate.mjs <character.json|file.zip> [more files]');
  process.exit(2);
}

let ok = true;
for (const file of files) {
  if (!(await check(file))) ok = false;
}
process.exit(ok ? 0 : 1);

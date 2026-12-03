// LightHA character format v1: parse, validate and evaluate.
//
// No dependencies and no DOM, so the previewer, the CLI and the tests share
// exactly one implementation. The future Kotlin renderer is meant to port
// this file function for function, so it stays plain on purpose.

export const LIMITS = {
  jsonBytes: 1024 * 1024,
  zipBytes: 8 * 1024 * 1024,
  zipEntries: 64,
  pngBytes: 4 * 1024 * 1024,
  pngSide: 2048,
  assets: 32,
  layers: 300,
  layersWarn: 150,
  groupDepth: 8,
  tracksPerState: 200,
  keysPerTrack: 64,
  pixelSide: 256,
  pixelFrames: 64,
  pathChars: 20000,
  canvasMin: 16,
  canvasMax: 2048,
};

export const STATE_NAMES = ['idle', 'listening', 'thinking', 'speaking', 'error'];
export const LAYER_TYPES = ['group', 'rect', 'circle', 'ellipse', 'path', 'polygon', 'text', 'image', 'pixels'];
export const BLENDS = ['normal', 'add', 'screen', 'multiply'];
export const EASES = ['linear', 'in', 'out', 'inOut', 'step'];
export const PROPS = ['x', 'y', 'rotate', 'scale', 'scaleX', 'scaleY', 'opacity', 'frame', 'fill', 'stroke', 'visible', 'r', 'w', 'h', 'rx', 'ry'];
export const INPUTS = ['level', 'time'];
export const WAVE_SHAPES = ['sin', 'triangle', 'square', 'saw', 'pulse'];
export const WAVE_MODULATORS = ['level', 'inverseLevel'];

// Which state to use when the character does not define the requested one.
const FALLBACK = {
  listening: ['idle'],
  thinking: ['idle'],
  speaking: ['listening', 'idle'],
  error: ['idle'],
};

const COLOR_PROPS = ['fill', 'stroke'];
const STEPPED_PROPS = ['frame', 'visible'];
const ADDITIVE_PROPS = ['x', 'y', 'rotate'];
const MULTIPLICATIVE_PROPS = ['scale', 'scaleX', 'scaleY', 'opacity'];
const BINDABLE_PROPS = PROPS.filter((p) => !COLOR_PROPS.includes(p) && p !== 'visible');

const TOP_KEYS = ['format', 'version', 'name', 'author', 'description', 'license', 'canvas', 'palette', 'assets', 'layers', 'states'];
const COMMON_LAYER_KEYS = ['id', 'type', 'x', 'y', 'rotate', 'scale', 'pivot', 'opacity', 'visible', 'blend'];
const TYPE_KEYS = {
  group: ['children'],
  rect: ['w', 'h', 'r', 'fill', 'stroke', 'strokeWidth'],
  circle: ['cx', 'cy', 'r', 'fill', 'stroke', 'strokeWidth'],
  ellipse: ['cx', 'cy', 'rx', 'ry', 'fill', 'stroke', 'strokeWidth'],
  path: ['d', 'fill', 'stroke', 'strokeWidth', 'lineCap'],
  polygon: ['points', 'fill', 'stroke', 'strokeWidth'],
  text: ['text', 'size', 'fill', 'align', 'weight'],
  image: ['asset', 'w', 'h', 'frame', 'pixelated', 'tint'],
  pixels: ['grid', 'frames', 'colors', 'pixel', 'frame'],
};
const STATE_KEYS = ['tracks', 'waves', 'bind', 'set', 'transition'];

const HEX_RE = /^#([0-9a-fA-F]{6})([0-9a-fA-F]{2})?$/;
const SLOT_RE = /^[A-Za-z][A-Za-z0-9_-]{0,31}$/;

const has = (o, k) => Object.prototype.hasOwnProperty.call(o, k);
const isObj = (v) => v !== null && typeof v === 'object' && !Array.isArray(v);
const isNum = (v) => typeof v === 'number' && Number.isFinite(v);
const clamp = (v, lo, hi) => Math.min(hi, Math.max(lo, v));
const esc = (key) => String(key).replace(/~/g, '~0').replace(/\//g, '~1');

// ---------------------------------------------------------------- colors

/** "#rrggbb", "#rrggbbaa" or "@slot" -> {r,g,b,a} (r,g,b 0-255, a 0-1), or null. */
export function parseColor(value, palette = {}) {
  if (typeof value !== 'string') return null;
  if (value[0] === '@') {
    const literal = has(palette, value.slice(1)) ? palette[value.slice(1)] : null;
    // A palette entry must itself be a literal, so slots cannot chain.
    return typeof literal === 'string' && literal[0] !== '@' ? parseColor(literal) : null;
  }
  const m = HEX_RE.exec(value);
  if (!m) return null;
  return {
    r: parseInt(m[1].slice(0, 2), 16),
    g: parseInt(m[1].slice(2, 4), 16),
    b: parseInt(m[1].slice(4, 6), 16),
    a: m[2] ? parseInt(m[2], 16) / 255 : 1,
  };
}

export function colorToHex(c) {
  const h = (n) => Math.round(clamp(n, 0, 255)).toString(16).padStart(2, '0');
  return '#' + h(c.r) + h(c.g) + h(c.b) + (c.a < 1 ? h(c.a * 255) : '');
}

/** Straight RGBA interpolation between two parsed colors. */
export function lerpColor(a, b, k) {
  return {
    r: a.r + (b.r - a.r) * k,
    g: a.g + (b.g - a.g) * k,
    b: a.b + (b.b - a.b) * k,
    a: a.a + (b.a - a.a) * k,
  };
}

// ---------------------------------------------------------------- easing

export function ease(name, x) {
  const k = clamp(x, 0, 1);
  switch (name) {
    case 'linear': return k;
    case 'in': return k * k * k;
    case 'out': return 1 - (1 - k) ** 3;
    case 'step': return k < 1 ? 0 : 1;
    default: return k < 0.5 ? 4 * k * k * k : 1 - (-2 * k + 2) ** 3 / 2; // inOut
  }
}

// ----------------------------------------------------------------- paths

const PATH_ARGS = { M: 2, L: 2, H: 1, V: 1, C: 6, Q: 4, A: 7, Z: 0 };

/**
 * Checks SVG path data against the supported subset (M L H V C Q A Z,
 * absolute and relative). The drawing side hands the same string to the
 * platform's own path parser; this only decides whether it is allowed.
 * Returns {ok, error, commands}.
 */
export function parsePathSubset(d) {
  const fail = (error) => ({ ok: false, error, commands: [] });
  if (typeof d !== 'string' || d.trim() === '') return fail('path data must be a non-empty string');

  const tokens = [];
  const re = /[\s,]*(?:([A-Za-z])|([-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?))/y;
  let pos = 0;
  for (;;) {
    re.lastIndex = pos;
    const m = re.exec(d);
    if (!m) break;
    pos = re.lastIndex;
    if (m[1] !== undefined) {
      if (!(m[1].toUpperCase() in PATH_ARGS)) return fail(`unsupported path command '${m[1]}'`);
      tokens.push({ cmd: m[1] });
    } else {
      tokens.push({ num: Number(m[2]) });
    }
  }
  if (!/^[\s,]*$/.test(d.slice(pos))) return fail(`unexpected character '${d.slice(pos).trim()[0]}' in path data`);
  if (!tokens.length || tokens[0].cmd === undefined || tokens[0].cmd.toUpperCase() !== 'M') {
    return fail("path data must start with 'M'");
  }

  const commands = [];
  let i = 0;
  while (i < tokens.length) {
    const t = tokens[i];
    if (t.cmd === undefined) return fail('number without a path command');
    i++;
    const upper = t.cmd.toUpperCase();
    const count = PATH_ARGS[upper];
    if (count === 0) {
      commands.push({ cmd: t.cmd, args: [] });
      continue;
    }
    let cmd = t.cmd;
    let groups = 0;
    while (i < tokens.length && tokens[i].cmd === undefined) {
      const args = [];
      for (let j = 0; j < count; j++) {
        if (i >= tokens.length || tokens[i].cmd !== undefined) return fail(`'${cmd}' needs ${count} numbers per group`);
        args.push(tokens[i++].num);
      }
      if (upper === 'A' && ![3, 4].every((f) => args[f] === 0 || args[f] === 1)) return fail('arc flags must be 0 or 1');
      if (!args.every(Number.isFinite)) return fail('path numbers must be finite');
      commands.push({ cmd, args });
      groups++;
      // Extra pairs after a moveto are implicit linetos.
      if (upper === 'M') cmd = t.cmd === 'M' ? 'L' : 'l';
    }
    if (groups === 0) return fail(`'${t.cmd}' needs ${count} numbers`);
  }
  return { ok: true, error: null, commands };
}

/** Bounding box of a path's end and control points (close enough for a pivot). */
function pathBounds(d) {
  const parsed = parsePathSubset(d);
  if (!parsed.ok) return null;
  let cx = 0, cy = 0, sx = 0, sy = 0;
  const pts = [];
  for (const { cmd, args: a } of parsed.commands) {
    const rel = cmd === cmd.toLowerCase();
    const ox = rel ? cx : 0;
    const oy = rel ? cy : 0;
    switch (cmd.toUpperCase()) {
      case 'M': cx = ox + a[0]; cy = oy + a[1]; sx = cx; sy = cy; pts.push([cx, cy]); break;
      case 'L': cx = ox + a[0]; cy = oy + a[1]; pts.push([cx, cy]); break;
      case 'H': cx = ox + a[0]; pts.push([cx, cy]); break;
      case 'V': cy = oy + a[0]; pts.push([cx, cy]); break;
      case 'C': pts.push([ox + a[0], oy + a[1]], [ox + a[2], oy + a[3]]); cx = ox + a[4]; cy = oy + a[5]; pts.push([cx, cy]); break;
      case 'Q': pts.push([ox + a[0], oy + a[1]]); cx = ox + a[2]; cy = oy + a[3]; pts.push([cx, cy]); break;
      case 'A': cx = ox + a[5]; cy = oy + a[6]; pts.push([cx, cy]); break;
      default: cx = sx; cy = sy; // Z
    }
  }
  return boundsOf(pts);
}

function boundsOf(pts) {
  if (!pts.length) return null;
  const xs = pts.map((p) => p[0]);
  const ys = pts.map((p) => p[1]);
  return { minX: Math.min(...xs), maxX: Math.max(...xs), minY: Math.min(...ys), maxY: Math.max(...ys) };
}

/** Where a layer rotates and scales around when it has no explicit `pivot`. */
export function layerPivot(layer) {
  switch (layer.type) {
    case 'rect': return [(layer.w || 0) / 2, (layer.h || 0) / 2];
    case 'circle': return [layer.cx || 0, layer.cy || 0];
    case 'ellipse': return [layer.cx || 0, layer.cy || 0];
    case 'path': {
      const b = pathBounds(layer.d);
      return b ? [(b.minX + b.maxX) / 2, (b.minY + b.maxY) / 2] : [0, 0];
    }
    case 'polygon': {
      const b = Array.isArray(layer.points) ? boundsOf(layer.points.filter((p) => Array.isArray(p))) : null;
      return b ? [(b.minX + b.maxX) / 2, (b.minY + b.maxY) / 2] : [0, 0];
    }
    case 'pixels': {
      const rows = pixelRows(layer, 0);
      const s = layer.pixel ?? 1;
      return [((rows[0] || '').length * s) / 2, (rows.length * s) / 2];
    }
    default: return [0, 0]; // group, text, image: top-left
  }
}

/** Rows of a pixels layer for a frame index (wraps around the frame list). */
export function pixelRows(layer, frame) {
  if (Array.isArray(layer.frames) && layer.frames.length) {
    return layer.frames[((frame % layer.frames.length) + layer.frames.length) % layer.frames.length];
  }
  return layer.grid || [];
}

// ------------------------------------------------------------ validation

/**
 * Checks a parsed character.json. `files` (zip path -> {width, height, bytes})
 * is optional; when given, image assets are checked against it.
 */
export function validate(obj, files) {
  const ctx = {
    errors: [],
    warnings: [],
    palette: {},
    used: new Set(),
    layers: new Map(), // id -> type
    assets: {},
    files,
    layerCount: 0,
    touched: new Set(), // "layerId:prop" pairs that a state can change
  };
  const err = (path, message) => ctx.errors.push({ path, message });
  const warn = (path, message) => ctx.warnings.push({ path, message });
  ctx.err = err;
  ctx.warn = warn;

  if (!isObj(obj)) {
    err('', 'character.json must be a JSON object');
    return { errors: ctx.errors, warnings: ctx.warnings };
  }

  for (const key of Object.keys(obj)) {
    if (!TOP_KEYS.includes(key)) warn(`/${esc(key)}`, `unknown property '${key}' (ignored)`);
  }
  if (obj.format !== 'lightha-character') err('/format', "must be 'lightha-character'");
  if (obj.version !== 1) err('/version', 'must be 1');
  checkString(ctx, obj, 'name', '', { required: true, max: 64 });
  for (const key of ['author', 'description', 'license']) checkString(ctx, obj, key, '', { max: 2000 });

  checkCanvas(ctx, obj.canvas);
  checkPalette(ctx, obj.palette);
  checkAssets(ctx, obj.assets);

  if (!Array.isArray(obj.layers)) {
    err('/layers', 'must be an array of layers');
  } else {
    checkLayers(ctx, obj.layers, '/layers', 1);
    if (ctx.layerCount > LIMITS.layers) err('/layers', `too many layers: ${ctx.layerCount} (max ${LIMITS.layers})`);
    else if (ctx.layerCount > LIMITS.layersWarn) warn('/layers', `${ctx.layerCount} layers may be slow on older tablets`);
  }

  checkStates(ctx, obj.states);

  for (const slot of Object.keys(ctx.palette)) {
    if (!ctx.used.has(slot)) warn(`/palette/${esc(slot)}`, `palette slot '${slot}' is never used`);
  }
  warnHiddenLayers(ctx, obj.layers);

  return { errors: ctx.errors, warnings: ctx.warnings };
}

function checkString(ctx, o, key, path, { required = false, max = Infinity } = {}) {
  const v = o[key];
  if (v === undefined) {
    if (required) ctx.err(`${path}/${key}`, 'is required');
    return;
  }
  if (typeof v !== 'string') ctx.err(`${path}/${key}`, 'must be a string');
  else if (required && v.trim() === '') ctx.err(`${path}/${key}`, 'must not be empty');
  else if (v.length > max) ctx.err(`${path}/${key}`, `too long (max ${max} characters)`);
}

function checkNum(ctx, o, key, path, { min = -Infinity, max = Infinity, int = false, required = false, above = null } = {}) {
  const v = o[key];
  const p = `${path}/${key}`;
  if (v === undefined) {
    if (required) ctx.err(p, 'is required');
    return;
  }
  if (!isNum(v)) ctx.err(p, 'must be a number');
  else if (int && !Number.isInteger(v)) ctx.err(p, 'must be a whole number');
  else if (v < min || v > max) ctx.err(p, `must be between ${min} and ${max}`);
  else if (above !== null && v <= above) ctx.err(p, `must be greater than ${above}`);
}

function checkBool(ctx, o, key, path) {
  if (o[key] !== undefined && typeof o[key] !== 'boolean') ctx.err(`${path}/${key}`, 'must be true or false');
}

function checkEnum(ctx, o, key, path, allowed) {
  if (o[key] !== undefined && !allowed.includes(o[key])) ctx.err(`${path}/${key}`, `must be one of: ${allowed.join(', ')}`);
}

function checkPair(ctx, v, path, what) {
  if (!Array.isArray(v) || v.length !== 2 || !v.every(isNum)) ctx.err(path, `${what} must be two numbers [a, b]`);
}

function checkColor(ctx, v, path) {
  if (typeof v !== 'string') {
    ctx.err(path, 'color must be a string like "#rrggbb", "#rrggbbaa" or "@slot"');
  } else if (v[0] === '@') {
    const slot = v.slice(1);
    if (has(ctx.palette, slot)) ctx.used.add(slot);
    else ctx.err(path, `unknown palette slot '${slot}'`);
  } else if (!HEX_RE.test(v)) {
    ctx.err(path, `invalid color '${v}' (use "#rrggbb", "#rrggbbaa" or "@slot")`);
  }
}

function checkPaint(ctx, v, path) {
  if (!isObj(v)) return checkColor(ctx, v, path);
  const kinds = ['linear', 'radial'].filter((k) => has(v, k));
  if (kinds.length !== 1) return ctx.err(path, 'gradient needs exactly one of "linear" or "radial"');
  const [kind] = kinds;
  const want = kind === 'linear' ? 4 : 3;
  if (!Array.isArray(v[kind]) || v[kind].length !== want || !v[kind].every(isNum)) {
    ctx.err(`${path}/${kind}`, `must be ${want} numbers`);
  }
  if (!Array.isArray(v.stops) || v.stops.length < 2) return ctx.err(`${path}/stops`, 'needs at least two stops [offset, color]');
  v.stops.forEach((s, i) => {
    if (!Array.isArray(s) || s.length !== 2 || !isNum(s[0]) || s[0] < 0 || s[0] > 1) {
      ctx.err(`${path}/stops/${i}`, 'must be [offset 0-1, color]');
    } else {
      checkColor(ctx, s[1], `${path}/stops/${i}/1`);
    }
  });
}

function checkCanvas(ctx, c) {
  if (!isObj(c)) return ctx.err('/canvas', 'must be an object with width and height');
  for (const k of ['width', 'height']) {
    checkNum(ctx, c, k, '/canvas', { min: LIMITS.canvasMin, max: LIMITS.canvasMax, required: true, int: true });
  }
}

function checkPalette(ctx, p) {
  if (p === undefined) return;
  if (!isObj(p)) return ctx.err('/palette', 'must be an object of slot name -> color');
  for (const [slot, value] of Object.entries(p)) {
    const path = `/palette/${esc(slot)}`;
    if (!SLOT_RE.test(slot)) ctx.err(path, 'slot names are letters, digits, - and _ (start with a letter, max 32)');
    if (typeof value !== 'string' || !HEX_RE.test(value)) ctx.err(path, 'must be a literal color "#rrggbb" or "#rrggbbaa"');
    else ctx.palette[slot] = value;
  }
}

/** A src must stay inside the zip: relative, no "..", no URL, and a .png. */
function checkSrc(ctx, src, path) {
  if (typeof src !== 'string' || src === '') return ctx.err(path, 'must be a relative path string');
  if (src.includes('://') || /^[a-zA-Z][a-zA-Z0-9+.-]*:/.test(src)) return ctx.err(path, 'URLs are not allowed; use a path inside the zip');
  if (src.startsWith('/') || src.includes('\\')) return ctx.err(path, 'must be a relative path with forward slashes');
  if (src.split('/').some((part) => part === '..' || part === '' || part === '.')) return ctx.err(path, "must not contain '..' or empty segments");
  if (!/\.png$/i.test(src)) return ctx.err(path, 'must be a .png file');
}

function checkAssets(ctx, assets) {
  if (assets === undefined) return;
  if (!isObj(assets)) return ctx.err('/assets', 'must be an object of name -> {src}');
  const names = Object.keys(assets);
  if (names.length > LIMITS.assets) ctx.err('/assets', `too many assets: ${names.length} (max ${LIMITS.assets})`);
  for (const name of names) {
    const a = assets[name];
    const path = `/assets/${esc(name)}`;
    if (!isObj(a)) {
      ctx.err(path, 'must be an object with a src');
      continue;
    }
    checkSrc(ctx, a.src, `${path}/src`);
    checkNum(ctx, a, 'frameWidth', path, { min: 1, int: true });
    checkNum(ctx, a, 'frameHeight', path, { min: 1, int: true });
    if ((a.frameWidth === undefined) !== (a.frameHeight === undefined)) {
      ctx.err(path, 'frameWidth and frameHeight go together');
    }
    for (const key of Object.keys(a)) {
      if (!['src', 'frameWidth', 'frameHeight'].includes(key)) ctx.warn(`${path}/${esc(key)}`, `unknown property '${key}' (ignored)`);
    }
    ctx.assets[name] = a;
    if (ctx.files && typeof a.src === 'string') checkAssetFile(ctx, a, path);
  }
}

function checkAssetFile(ctx, a, path) {
  const f = ctx.files[a.src];
  if (!f) return ctx.err(`${path}/src`, `file '${a.src}' is not in the zip`);
  if (f.bytes > LIMITS.pngBytes) ctx.err(`${path}/src`, `PNG is larger than ${LIMITS.pngBytes / 1024 / 1024} MB`);
  if (f.width > LIMITS.pngSide || f.height > LIMITS.pngSide) {
    ctx.err(`${path}/src`, `PNG is ${f.width}x${f.height}; the maximum is ${LIMITS.pngSide}x${LIMITS.pngSide}`);
  }
  if (isNum(a.frameWidth) && isNum(f.width) && (a.frameWidth > f.width || a.frameHeight > f.height)) {
    ctx.err(path, 'frame size is larger than the image');
  }
}

function checkLayers(ctx, layers, path, depth) {
  layers.forEach((layer, i) => checkLayer(ctx, layer, `${path}/${i}`, depth));
}

function checkLayer(ctx, layer, path, depth) {
  ctx.layerCount++;
  if (!isObj(layer)) return ctx.err(path, 'a layer must be an object');

  if (typeof layer.id !== 'string' || layer.id === '') {
    ctx.err(`${path}/id`, 'is required (a unique name)');
  } else if (ctx.layers.has(layer.id)) {
    ctx.err(`${path}/id`, `duplicate layer id '${layer.id}'`);
  } else {
    ctx.layers.set(layer.id, layer.type);
  }

  if (!LAYER_TYPES.includes(layer.type)) {
    ctx.err(`${path}/type`, `unknown layer type '${layer.type}' (use: ${LAYER_TYPES.join(', ')})`);
    return;
  }
  const allowed = [...COMMON_LAYER_KEYS, ...TYPE_KEYS[layer.type]];
  for (const key of Object.keys(layer)) {
    if (!allowed.includes(key)) ctx.warn(`${path}/${esc(key)}`, `unknown property '${key}' for ${layer.type} (ignored)`);
  }

  checkNum(ctx, layer, 'x', path);
  checkNum(ctx, layer, 'y', path);
  checkNum(ctx, layer, 'rotate', path);
  checkNum(ctx, layer, 'opacity', path, { min: 0, max: 1 });
  checkBool(ctx, layer, 'visible', path);
  checkEnum(ctx, layer, 'blend', path, BLENDS);
  if (layer.scale !== undefined && !isNum(layer.scale)) checkPair(ctx, layer.scale, `${path}/scale`, 'scale');
  if (layer.pivot !== undefined) checkPair(ctx, layer.pivot, `${path}/pivot`, 'pivot');

  const shape = () => {
    if (layer.fill !== undefined) checkPaint(ctx, layer.fill, `${path}/fill`);
    if (layer.stroke !== undefined) checkPaint(ctx, layer.stroke, `${path}/stroke`);
    checkNum(ctx, layer, 'strokeWidth', path, { min: 0 });
  };

  switch (layer.type) {
    case 'group':
      if (!Array.isArray(layer.children)) ctx.err(`${path}/children`, 'must be an array of layers');
      else if (depth >= LIMITS.groupDepth) ctx.err(`${path}/children`, `groups are nested too deep (max ${LIMITS.groupDepth})`);
      else checkLayers(ctx, layer.children, `${path}/children`, depth + 1);
      break;
    case 'rect':
      checkNum(ctx, layer, 'w', path, { required: true, min: 0 });
      checkNum(ctx, layer, 'h', path, { required: true, min: 0 });
      checkNum(ctx, layer, 'r', path, { min: 0 });
      shape();
      break;
    case 'circle':
      checkNum(ctx, layer, 'cx', path, { required: true });
      checkNum(ctx, layer, 'cy', path, { required: true });
      checkNum(ctx, layer, 'r', path, { required: true, min: 0 });
      shape();
      break;
    case 'ellipse':
      for (const k of ['cx', 'cy']) checkNum(ctx, layer, k, path, { required: true });
      for (const k of ['rx', 'ry']) checkNum(ctx, layer, k, path, { required: true, min: 0 });
      shape();
      break;
    case 'path': {
      if (typeof layer.d !== 'string') ctx.err(`${path}/d`, 'is required (SVG path data)');
      else if (layer.d.length > LIMITS.pathChars) ctx.err(`${path}/d`, `path data is longer than ${LIMITS.pathChars} characters`);
      else {
        const parsed = parsePathSubset(layer.d);
        if (!parsed.ok) ctx.err(`${path}/d`, parsed.error);
      }
      checkEnum(ctx, layer, 'lineCap', path, ['round', 'butt', 'square']);
      shape();
      break;
    }
    case 'polygon':
      if (!Array.isArray(layer.points) || layer.points.length < 3) ctx.err(`${path}/points`, 'needs at least 3 points [[x, y], ...]');
      else layer.points.forEach((p, i) => checkPair(ctx, p, `${path}/points/${i}`, 'point'));
      shape();
      break;
    case 'text':
      checkString(ctx, layer, 'text', path, { required: true, max: 200 });
      checkNum(ctx, layer, 'size', path, { required: true, above: 0 });
      checkEnum(ctx, layer, 'align', path, ['start', 'middle', 'end']);
      checkEnum(ctx, layer, 'weight', path, ['normal', 'bold']);
      if (layer.fill !== undefined) checkPaint(ctx, layer.fill, `${path}/fill`);
      break;
    case 'image':
      if (typeof layer.asset !== 'string') ctx.err(`${path}/asset`, 'is required (an asset name)');
      else if (!has(ctx.assets, layer.asset)) ctx.err(`${path}/asset`, `unknown asset '${layer.asset}'`);
      checkNum(ctx, layer, 'w', path, { required: true, above: 0 });
      checkNum(ctx, layer, 'h', path, { required: true, above: 0 });
      checkNum(ctx, layer, 'frame', path, { min: 0, int: true });
      checkBool(ctx, layer, 'pixelated', path);
      if (layer.tint !== undefined) checkColor(ctx, layer.tint, `${path}/tint`);
      break;
    case 'pixels':
      checkPixels(ctx, layer, path);
      break;
  }
}

function checkPixels(ctx, layer, path) {
  checkNum(ctx, layer, 'pixel', path, { above: 0 });
  checkNum(ctx, layer, 'frame', path, { min: 0, int: true });

  if (!isObj(layer.colors)) ctx.err(`${path}/colors`, 'is required (an object of character -> color)');
  else {
    for (const [key, value] of Object.entries(layer.colors)) {
      if ([...key].length !== 1) ctx.err(`${path}/colors/${esc(key)}`, 'color keys must be a single character');
      else if (key === '.' || key === ' ') ctx.err(`${path}/colors/${esc(key)}`, "'.' and ' ' are always transparent");
      checkColor(ctx, value, `${path}/colors/${esc(key)}`);
    }
  }

  if ((layer.grid === undefined) === (layer.frames === undefined)) {
    return ctx.err(path, 'use exactly one of "grid" or "frames"');
  }
  let sets;
  if (layer.grid !== undefined) {
    sets = [[layer.grid, `${path}/grid`]];
  } else if (!Array.isArray(layer.frames) || layer.frames.length === 0) {
    return ctx.err(`${path}/frames`, 'must be a non-empty array of grids');
  } else if (layer.frames.length > LIMITS.pixelFrames) {
    return ctx.err(`${path}/frames`, `too many frames: ${layer.frames.length} (max ${LIMITS.pixelFrames})`);
  } else {
    sets = layer.frames.map((rows, i) => [rows, `${path}/frames/${i}`]);
  }

  let width = null;
  let height = null;
  for (const [rows, p] of sets) {
    if (!Array.isArray(rows) || rows.length === 0 || !rows.every((r) => typeof r === 'string')) {
      ctx.err(p, 'must be a non-empty array of strings');
      continue;
    }
    const w = [...rows[0]].length;
    if (rows.length > LIMITS.pixelSide || w > LIMITS.pixelSide) {
      ctx.err(p, `grid is too big (max ${LIMITS.pixelSide}x${LIMITS.pixelSide})`);
      continue;
    }
    if (rows.some((r) => [...r].length !== w)) ctx.err(p, 'all rows must have the same length');
    if (width === null) {
      width = w;
      height = rows.length;
    } else if (w !== width || rows.length !== height) {
      ctx.err(p, 'every frame must have the same size as the first');
    }
    if (isObj(layer.colors)) {
      const missing = new Set();
      for (const row of rows) for (const ch of row) if (ch !== '.' && ch !== ' ' && !has(layer.colors, ch)) missing.add(ch);
      if (missing.size) ctx.err(p, `no color defined for: ${[...missing].map((c) => `'${c}'`).join(' ')}`);
    }
  }
}

function checkValueForProp(ctx, prop, value, path) {
  if (COLOR_PROPS.includes(prop) || prop === 'tint') return prop === 'fill' ? checkPaint(ctx, value, path) : checkColor(ctx, value, path);
  if (prop === 'visible') {
    if (typeof value !== 'boolean') ctx.err(path, 'must be true or false');
  } else if (!isNum(value)) {
    ctx.err(path, 'must be a number');
  } else if (prop === 'frame' && (value < 0 || !Number.isInteger(value))) {
    ctx.err(path, 'frame must be a whole number, 0 or more');
  }
}

function checkStates(ctx, states) {
  if (!isObj(states)) return ctx.err('/states', "must be an object with at least an 'idle' state");
  if (!has(states, 'idle')) ctx.err('/states/idle', "the 'idle' state is required");
  if (!has(states, 'error')) ctx.warn('/states/error', "no 'error' state; the character will look idle on errors");

  for (const [name, state] of Object.entries(states)) {
    const path = `/states/${esc(name)}`;
    if (!STATE_NAMES.includes(name)) ctx.warn(path, `unknown state '${name}' (ignored)`);
    if (!isObj(state)) {
      ctx.err(path, 'a state must be an object');
      continue;
    }
    for (const key of Object.keys(state)) {
      if (!STATE_KEYS.includes(key)) ctx.warn(`${path}/${esc(key)}`, `unknown property '${key}' (ignored)`);
    }
    checkNum(ctx, state, 'transition', path, { min: 0, max: 10 });
    if (state.tracks !== undefined) checkTracks(ctx, state.tracks, `${path}/tracks`);
    if (state.waves !== undefined) checkWaves(ctx, state.waves, `${path}/waves`);
    if (state.bind !== undefined) checkBinds(ctx, state.bind, `${path}/bind`);
    if (state.set !== undefined) checkSet(ctx, state.set, `${path}/set`);
  }
}

function checkLayerRef(ctx, o, path) {
  if (typeof o.layer !== 'string' || !ctx.layers.has(o.layer)) {
    ctx.err(`${path}/layer`, `unknown layer '${o.layer}'`);
    return false;
  }
  return true;
}

function checkTracks(ctx, tracks, path) {
  if (!Array.isArray(tracks)) return ctx.err(path, 'must be an array');
  if (tracks.length > LIMITS.tracksPerState) ctx.err(path, `too many tracks: ${tracks.length} (max ${LIMITS.tracksPerState})`);
  tracks.forEach((t, i) => {
    const p = `${path}/${i}`;
    if (!isObj(t)) return ctx.err(p, 'a track must be an object');
    const layerOk = checkLayerRef(ctx, t, p);
    const propOk = PROPS.includes(t.prop);
    if (!propOk) ctx.err(`${p}/prop`, `unknown property '${t.prop}' (use: ${PROPS.join(', ')})`);
    if (layerOk && propOk) ctx.touched.add(`${t.layer}:${t.prop}`);
    checkBool(ctx, t, 'loop', p);
    checkEnum(ctx, t, 'ease', p, EASES);
    for (const key of Object.keys(t)) {
      if (!['layer', 'prop', 'keys', 'loop', 'ease'].includes(key)) ctx.warn(`${p}/${esc(key)}`, `unknown property '${key}' (ignored)`);
    }
    if (!Array.isArray(t.keys) || t.keys.length === 0) return ctx.err(`${p}/keys`, 'needs at least one key [time, value]');
    if (t.keys.length > LIMITS.keysPerTrack) return ctx.err(`${p}/keys`, `too many keys: ${t.keys.length} (max ${LIMITS.keysPerTrack})`);
    let last = -Infinity;
    t.keys.forEach((k, j) => {
      const kp = `${p}/keys/${j}`;
      if (!Array.isArray(k) || k.length !== 2 || !isNum(k[0]) || k[0] < 0) return ctx.err(kp, 'must be [timeSeconds, value] with time 0 or more');
      if (k[0] <= last) ctx.err(kp, 'key times must be increasing');
      last = k[0];
      if (propOk) {
        // Gradients cannot be interpolated, so tracks only take plain colors.
        if (COLOR_PROPS.includes(t.prop)) checkColor(ctx, k[1], `${kp}/1`);
        else checkValueForProp(ctx, t.prop, k[1], `${kp}/1`);
      }
    });
  });
}

function checkWaves(ctx, waves, path) {
  if (!Array.isArray(waves)) return ctx.err(path, 'must be an array');
  if (waves.length > LIMITS.tracksPerState) ctx.err(path, `too many waves: ${waves.length} (max ${LIMITS.tracksPerState})`);
  waves.forEach((w, i) => {
    const p = `${path}/${i}`;
    if (!isObj(w)) return ctx.err(p, 'a wave must be an object');
    const layerOk = checkLayerRef(ctx, w, p);
    const propOk = BINDABLE_PROPS.includes(w.prop);
    if (!propOk) ctx.err(`${p}/prop`, `cannot wave '${w.prop}' (use: ${BINDABLE_PROPS.join(', ')})`);
    if (layerOk && propOk) ctx.touched.add(`${w.layer}:${w.prop}`);
    checkEnum(ctx, w, 'shape', p, WAVE_SHAPES);
    checkNum(ctx, w, 'period', p, { required: true, above: 0, max: 600 });
    checkNum(ctx, w, 'amp', p, { min: -10000, max: 10000 });
    checkNum(ctx, w, 'offset', p, { min: -10000, max: 10000 });
    checkNum(ctx, w, 'phase', p, { min: -1000, max: 1000 });
    checkNum(ctx, w, 'duty', p, { min: 0, max: 1 });
    checkEnum(ctx, w, 'by', p, WAVE_MODULATORS);
    for (const key of Object.keys(w)) {
      if (!['layer', 'prop', 'shape', 'period', 'amp', 'offset', 'phase', 'duty', 'by'].includes(key)) {
        ctx.warn(`${p}/${esc(key)}`, `unknown property '${key}' (ignored)`);
      }
    }
  });
}

function checkBinds(ctx, binds, path) {
  if (!Array.isArray(binds)) return ctx.err(path, 'must be an array');
  binds.forEach((b, i) => {
    const p = `${path}/${i}`;
    if (!isObj(b)) return ctx.err(p, 'a bind must be an object');
    const layerOk = checkLayerRef(ctx, b, p);
    const propOk = BINDABLE_PROPS.includes(b.prop);
    if (!propOk) ctx.err(`${p}/prop`, `cannot bind '${b.prop}' (use: ${BINDABLE_PROPS.join(', ')})`);
    if (layerOk && propOk) ctx.touched.add(`${b.layer}:${b.prop}`);
    if (!INPUTS.includes(b.input)) ctx.err(`${p}/input`, `unknown input '${b.input}' (use: ${INPUTS.join(', ')})`);
    checkPair(ctx, b.from, `${p}/from`, 'from');
    checkPair(ctx, b.to, `${p}/to`, 'to');
    if (Array.isArray(b.from) && b.from[0] === b.from[1]) ctx.err(`${p}/from`, 'the two values must differ');
    checkBool(ctx, b, 'clamp', p);
    for (const key of Object.keys(b)) {
      if (!['layer', 'prop', 'input', 'from', 'to', 'clamp'].includes(key)) ctx.warn(`${p}/${esc(key)}`, `unknown property '${key}' (ignored)`);
    }
  });
}

function checkSet(ctx, set, path) {
  if (!isObj(set)) return ctx.err(path, 'must be an object of layer id -> {prop: value}');
  for (const [id, props] of Object.entries(set)) {
    const p = `${path}/${esc(id)}`;
    if (!ctx.layers.has(id)) {
      ctx.err(p, `unknown layer '${id}'`);
      continue;
    }
    if (!isObj(props)) {
      ctx.err(p, 'must be an object of prop -> value');
      continue;
    }
    for (const [prop, value] of Object.entries(props)) {
      if (![...PROPS, 'tint'].includes(prop)) {
        ctx.err(`${p}/${esc(prop)}`, `unknown property '${prop}'`);
        continue;
      }
      ctx.touched.add(`${id}:${prop}`);
      checkValueForProp(ctx, prop, value, `${p}/${esc(prop)}`);
    }
  }
}

function warnHiddenLayers(ctx, layers, path = '/layers') {
  if (!Array.isArray(layers)) return;
  layers.forEach((layer, i) => {
    if (!isObj(layer)) return;
    const p = `${path}/${i}`;
    const neverVisible =
      (layer.visible === false && !ctx.touched.has(`${layer.id}:visible`)) ||
      (layer.opacity === 0 && !ctx.touched.has(`${layer.id}:opacity`));
    if (neverVisible) ctx.warn(p, `layer '${layer.id}' is never visible`);
    if (Array.isArray(layer.children)) warnHiddenLayers(ctx, layer.children, `${p}/children`);
  });
}

// ------------------------------------------------------------ evaluation

/** Falls back through the chain so a character never needs every state. */
export function resolveState(char, name) {
  const states = char.states || {};
  if (has(states, name)) return name;
  for (const candidate of FALLBACK[name] || []) {
    if (has(states, candidate)) return candidate;
  }
  return 'idle';
}

function resolvePaint(value, palette) {
  if (isObj(value)) {
    const out = { ...value, stops: value.stops.map(([offset, color]) => [offset, resolveColor(color, palette)]) };
    return out;
  }
  return resolveColor(value, palette);
}

function resolveColor(value, palette) {
  const c = parseColor(value, palette);
  return c ? colorToHex(c) : null;
}

function sampleTrack(track, t, palette) {
  const keys = track.keys;
  const end = keys[keys.length - 1][0];
  let time = t;
  if (track.loop !== false && end > 0) time = ((t % end) + end) % end;

  const isColor = COLOR_PROPS.includes(track.prop);
  const stepped = STEPPED_PROPS.includes(track.prop);
  if (time <= keys[0][0]) return keys[0][1];
  if (time >= end) return keys[keys.length - 1][1];

  let i = 0;
  while (keys[i + 1][0] <= time) i++;
  const [t0, v0] = keys[i];
  const [t1, v1] = keys[i + 1];
  if (stepped || track.ease === 'step') return v0;

  const k = ease(track.ease || 'inOut', (time - t0) / (t1 - t0));
  if (isColor) {
    const a = parseColor(v0, palette);
    const b = parseColor(v1, palette);
    return a && b ? colorToHex(lerpColor(a, b, k)) : undefined;
  }
  return v0 + (v1 - v0) * k;
}

/**
 * One repeating wave, -1..1 except `pulse` (0..1, a quick blink-style spike for `duty` of the period).
 * `phase` is in periods (0.25 = a quarter period later). This is how the built-in characters move:
 * bobbing, breathing, blinking and glowing are all waves, not hand-placed keyframes.
 */
export function waveShape(shape, x, duty = 0.1) {
  const f = x - Math.floor(x); // 0..1 position within the period
  switch (shape) {
    case 'triangle': return 1 - 4 * Math.abs(f - 0.5);
    case 'square': return f < 0.5 ? 1 : -1;
    case 'saw': return 2 * f - 1;
    case 'pulse': return f < duty ? Math.sin(Math.PI * (f / duty)) : 0;
    default: return Math.sin(2 * Math.PI * f);
  }
}

export function sampleWave(wave, t, level = 0) {
  const raw = waveShape(wave.shape || 'sin', t / wave.period + (wave.phase ?? 0), wave.duty ?? 0.1);
  let amp = wave.amp ?? 1;
  if (wave.by === 'level') amp *= clamp(level, 0, 1);
  else if (wave.by === 'inverseLevel') amp *= 1 - clamp(level, 0, 1);
  // Waves combine like binds: added to x/y/rotate, multiplied into scale/opacity. So the neutral
  // offset is 1 for the multiplied props, letting `{ "prop": "scale", "amp": 0.05 }` mean "breathe 5%".
  const neutral = MULTIPLICATIVE_PROPS.includes(wave.prop) ? 1 : 0;
  return (wave.offset ?? neutral) + amp * raw;
}

function mapBind(bind, input) {
  const [f0, f1] = bind.from;
  const [t0, t1] = bind.to;
  let k = (input - f0) / (f1 - f0);
  if (bind.clamp !== false) k = clamp(k, 0, 1);
  return t0 + (t1 - t0) * k;
}

function setProp(p, prop, value) {
  if (prop === 'scale') {
    p.scaleX = value;
    p.scaleY = value;
  } else {
    p[prop] = value;
  }
}

function bindProp(p, prop, value) {
  if (ADDITIVE_PROPS.includes(prop)) p[prop] += value;
  else if (prop === 'scale') {
    p.scaleX *= value;
    p.scaleY *= value;
  } else if (MULTIPLICATIVE_PROPS.includes(prop)) p[prop] *= value;
  else p[prop] = value;
}

function baseProps(layer) {
  const { children, id, scale, ...rest } = layer;
  const [sx, sy] = Array.isArray(scale) ? scale : [scale ?? 1, scale ?? 1];
  return {
    ...rest,
    x: layer.x ?? 0,
    y: layer.y ?? 0,
    rotate: layer.rotate ?? 0,
    scaleX: sx,
    scaleY: sy,
    opacity: layer.opacity ?? 1,
    visible: layer.visible ?? true,
    blend: layer.blend ?? 'normal',
    pivot: layer.pivot ?? layerPivot(layer),
  };
}

/**
 * Resolves every layer for one moment. Pure: same input, same output.
 * Order of application: layer definition, then the state's `set`, then its
 * tracks, then its binds. Returns Map<layerId, props> where each layer's props
 * are its own (local) values; parents' transforms are applied by the renderer.
 */
export function evaluate(char, stateName, t, inputs = { level: 0 }, palette = char.palette || {}) {
  const state = (char.states || {})[resolveState(char, stateName)] || {};
  const values = { level: inputs.level ?? 0, time: t };
  const tracks = new Map();
  const waves = new Map();
  const binds = new Map();
  for (const tr of state.tracks || []) push(tracks, tr.layer, tr);
  for (const w of state.waves || []) push(waves, w.layer, w);
  for (const b of state.bind || []) push(binds, b.layer, b);

  const out = new Map();
  const walk = (layers) => {
    for (const layer of layers) {
      out.set(layer.id, evaluateLayer(layer, state, tracks.get(layer.id), waves.get(layer.id), binds.get(layer.id), t, values, palette));
      if (Array.isArray(layer.children)) walk(layer.children);
    }
  };
  walk(char.layers || []);
  return out;
}

function push(map, key, value) {
  if (!map.has(key)) map.set(key, []);
  map.get(key).push(value);
}

function evaluateLayer(layer, state, tracks = [], waves = [], binds = [], t, values, palette) {
  const p = baseProps(layer);
  const overrides = (state.set && state.set[layer.id]) || {};
  for (const [prop, value] of Object.entries(overrides)) setProp(p, prop, value);

  for (const track of tracks) {
    const value = sampleTrack(track, t, palette);
    if (value !== undefined) setProp(p, track.prop, value);
  }
  for (const wave of waves) {
    bindProp(p, wave.prop, sampleWave(wave, t, values.level));
  }
  for (const bind of binds) {
    bindProp(p, bind.prop, mapBind(bind, values[bind.input]));
  }

  p.opacity = clamp(p.opacity, 0, 1);
  if (layer.type === 'image' || layer.type === 'pixels') p.frame = Math.max(0, Math.floor(p.frame ?? 0));
  for (const key of ['fill', 'stroke']) if (p[key] !== undefined) p[key] = resolvePaint(p[key], palette);
  if (p.tint !== undefined) p.tint = resolveColor(p.tint, palette);
  if (isObj(p.colors)) {
    p.colors = Object.fromEntries(Object.entries(p.colors).map(([k, v]) => [k, resolveColor(v, palette)]));
  }
  return p;
}

/**
 * Cross-fade between two evaluate() results; k=0 is all `a`, k=1 all `b`.
 * Numbers and colors blend, everything else switches halfway.
 */
export function mixResolved(a, b, k) {
  const out = new Map();
  for (const [id, pb] of b) {
    const pa = a.get(id);
    if (!pa || k >= 1) out.set(id, pb);
    else if (k <= 0) out.set(id, pa);
    else out.set(id, mixProps(pa, pb, k));
  }
  return out;
}

function mixProps(pa, pb, k) {
  const out = { ...pb };
  for (const key of Object.keys(pb)) {
    const va = pa[key];
    const vb = pb[key];
    if (va === undefined) continue;
    if (key !== 'frame' && isNum(va) && isNum(vb)) out[key] = va + (vb - va) * k;
    else if (['fill', 'stroke', 'tint'].includes(key) && typeof va === 'string' && typeof vb === 'string' && parseColor(va) && parseColor(vb)) {
      out[key] = colorToHex(lerpColor(parseColor(va), parseColor(vb), k));
    } else out[key] = k < 0.5 ? va : vb;
  }
  return out;
}

// ------------------------------------------------------------------- zip

/** Reads width/height from a PNG's IHDR chunk. */
export function readPngSize(bytes) {
  const sig = [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a];
  if (bytes.length < 24 || !sig.every((b, i) => bytes[i] === b)) throw new Error('not a PNG file');
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  if (view.getUint32(12) !== 0x49484452) throw new Error('PNG has no IHDR chunk');
  return { width: view.getUint32(16), height: view.getUint32(20) };
}

let crcTable = null;
function crc32(bytes) {
  if (!crcTable) {
    crcTable = new Uint32Array(256);
    for (let n = 0; n < 256; n++) {
      let c = n;
      for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
      crcTable[n] = c >>> 0;
    }
  }
  let crc = 0xffffffff;
  for (let i = 0; i < bytes.length; i++) crc = crcTable[(crc ^ bytes[i]) & 0xff] ^ (crc >>> 8);
  return (crc ^ 0xffffffff) >>> 0;
}

async function inflateRaw(data, limit) {
  const stream = new DecompressionStream('deflate-raw');
  const writer = stream.writable.getWriter();
  // A failure here also surfaces through the reader below.
  writer.write(data).then(() => writer.close()).catch(() => {});
  const reader = stream.readable.getReader();
  const chunks = [];
  let total = 0;
  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    total += value.length;
    if (total > limit) {
      await reader.cancel();
      throw new Error('zip entry is bigger than it says (possible zip bomb)');
    }
    chunks.push(value);
  }
  const out = new Uint8Array(total);
  let at = 0;
  for (const c of chunks) {
    out.set(c, at);
    at += c.length;
  }
  return out;
}

function checkZipName(name) {
  if (name === '' || name.startsWith('/') || name.includes('\\') || name.includes('://') || /^[a-zA-Z]:/.test(name)) {
    throw new Error(`unsafe file name in zip: '${name}'`);
  }
  if (name.split('/').some((part) => part === '..')) throw new Error(`unsafe file name in zip: '${name}'`);
}

/**
 * Reads a .lhchar (plain zip). Accepts STORED and deflated entries only.
 * Resolves to {json, files}; `files` maps each PNG's path to
 * {width, height, bytes (size), data (Uint8Array)}. Throws on anything unsafe
 * or outside the limits.
 */
export async function readZip(input) {
  const bytes = input instanceof Uint8Array ? input : new Uint8Array(input);
  if (bytes.length > LIMITS.zipBytes) throw new Error('zip is larger than 8 MB');
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  const u16 = (o) => view.getUint16(o, true);
  const u32 = (o) => view.getUint32(o, true);

  let eocd = -1;
  for (let i = bytes.length - 22; i >= Math.max(0, bytes.length - 22 - 65535); i--) {
    if (u32(i) === 0x06054b50) {
      eocd = i;
      break;
    }
  }
  if (eocd < 0) throw new Error('not a zip file');
  if (eocd >= 20 && u32(eocd - 20) === 0x07064b50) throw new Error('zip64 is not supported');
  const count = u16(eocd + 10);
  const cdSize = u32(eocd + 12);
  const cdOffset = u32(eocd + 16);
  if (count === 0xffff || cdSize === 0xffffffff || cdOffset === 0xffffffff) throw new Error('zip64 is not supported');
  if (u16(eocd + 4) !== 0 || u16(eocd + 6) !== 0) throw new Error('multi-part zips are not supported');
  if (count > LIMITS.zipEntries) throw new Error(`zip has too many files (max ${LIMITS.zipEntries})`);
  if (cdOffset + cdSize > eocd) throw new Error('zip directory is damaged');

  const decoder = new TextDecoder('utf-8', { fatal: true });
  const seen = new Set();
  const entries = [];
  let pos = cdOffset;
  let totalSize = 0;
  for (let n = 0; n < count; n++) {
    if (pos + 46 > bytes.length || u32(pos) !== 0x02014b50) throw new Error('zip directory is damaged');
    const flags = u16(pos + 8);
    const method = u16(pos + 10);
    const crc = u32(pos + 16);
    const compressed = u32(pos + 20);
    const size = u32(pos + 24);
    const nameLen = u16(pos + 28);
    const extraLen = u16(pos + 30);
    const commentLen = u16(pos + 32);
    const localOffset = u32(pos + 42);
    const name = decoder.decode(bytes.subarray(pos + 46, pos + 46 + nameLen));
    pos += 46 + nameLen + extraLen + commentLen;

    if (flags & 0x41) throw new Error('encrypted zips are not supported');
    if (compressed === 0xffffffff || size === 0xffffffff || localOffset === 0xffffffff) throw new Error('zip64 is not supported');
    if (method !== 0 && method !== 8) throw new Error(`unsupported zip compression (method ${method})`);
    checkZipName(name);
    if (seen.has(name)) throw new Error(`duplicate file in zip: '${name}'`);
    seen.add(name);
    if (name.endsWith('/')) continue;
    totalSize += size;
    if (totalSize > LIMITS.zipBytes) throw new Error('zip contents are larger than 8 MB');
    entries.push({ name, method, crc, compressed, size, localOffset });
  }

  const read = async (e) => {
    const o = e.localOffset;
    if (o + 30 > bytes.length || u32(o) !== 0x04034b50) throw new Error(`damaged zip entry '${e.name}'`);
    const start = o + 30 + u16(o + 26) + u16(o + 28);
    if (start + e.compressed > bytes.length) throw new Error(`damaged zip entry '${e.name}'`);
    const raw = bytes.subarray(start, start + e.compressed);
    const data = e.method === 0 ? raw : await inflateRaw(raw, e.size);
    if (data.length !== e.size) throw new Error(`size mismatch for '${e.name}'`);
    if (crc32(data) !== e.crc) throw new Error(`checksum mismatch for '${e.name}'`);
    return data;
  };

  const jsonEntry = entries.find((e) => e.name === 'character.json');
  if (!jsonEntry) throw new Error('character.json not found at the top of the zip');
  if (jsonEntry.size > LIMITS.jsonBytes) throw new Error('character.json is larger than 1 MB');
  let json;
  try {
    json = JSON.parse(decoder.decode(await read(jsonEntry)));
  } catch (e) {
    throw new Error(`character.json is not valid JSON: ${e.message}`);
  }

  const files = {};
  for (const e of entries) {
    if (!/\.png$/i.test(e.name)) continue;
    if (e.size > LIMITS.pngBytes) throw new Error(`'${e.name}' is larger than 4 MB`);
    const data = await read(e);
    const { width, height } = readPngSize(data);
    if (width > LIMITS.pngSide || height > LIMITS.pngSide) {
      throw new Error(`'${e.name}' is ${width}x${height}; the maximum is ${LIMITS.pngSide}x${LIMITS.pngSide}`);
    }
    files[e.name] = { width, height, bytes: data.length, data };
  }
  return { json, files };
}

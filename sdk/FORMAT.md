# LightHA character format, version 1

This is the full reference for a LightHA assistant character. If you only want to make one, start with the [README](README.md) and the [AI prompts](prompts/); come back here when you want the exact rules.

A character is a drawing plus a small amount of motion for each of the five assistant states: `idle`, `listening`, `thinking`, `speaking` and `error`. The app (later) draws it at the size chosen in settings, so it only has to be drawn once.

## Files

A character is one of two things:

- **`character.json`**: a single text file with all the art inside it (shapes and pixel art).
- **`.lhchar`**: a plain zip file with `character.json` at the top, plus any PNG pictures it uses. You can rename a `.zip` to `.lhchar` or the other way round; they are the same thing.

## The shape of the file

```json
{
  "format": "lightha-character",
  "version": 1,
  "name": "Pip",
  "author": "You",
  "description": "A small friendly robot",
  "license": "CC0-1.0",
  "canvas": { "width": 120, "height": 140 },
  "palette": { "body": "#9aa5b1", "light": "#56ccf2", "face": "#1d2430" },
  "assets": { "sheet": { "src": "pip.png", "frameWidth": 64, "frameHeight": 64 } },
  "layers": [],
  "states": { "idle": {} }
}
```

| Field | Needed | Meaning |
| --- | --- | --- |
| `format`, `version` | yes | Always `"lightha-character"` and `1`. |
| `name` | yes | Shown to people. Up to 64 characters. |
| `author`, `description`, `license` | no | Free text. Say who made it and under what license it may be shared. |
| `canvas` | yes | The drawing area, in drawing units (not screen pixels), 16 to 2048 each way. The app scales the whole character to fit its size setting and keeps the proportions. The top-left corner is `0,0` and **y points down**. |
| `palette` | no | Named colors. See below. |
| `assets` | no | Named PNG pictures (zip only). |
| `layers` | yes | What to draw, back to front. |
| `states` | yes | How it moves in each state. Only `idle` is required. |

Unknown extra fields are not an error: you get a warning and they are ignored, so newer files still open in older tools.

## Colors and the palette

Anywhere a color is allowed you can write:

- `"#rrggbb"`, for example `"#56ccf2"`
- `"#rrggbbaa"`, with transparency, for example `"#00000040"` (a soft black shadow)
- `"@name"`, which means "the palette color called name"

Short `#rgb` colors are not allowed. Use the palette for every color a person might want to change: the previewer (and later the app) shows one color picker per palette entry. Palette entries must be plain `#rrggbb` or `#rrggbbaa` colors, not `@` references. Slot names use letters, digits, `-` and `_`, start with a letter, and are at most 32 characters.

## Layers

`layers` is a list drawn in order: the first entry is at the back. Every layer needs a unique `id` (a name you choose) and a `type`. These optional fields work on every type:

| Field | Default | Meaning |
| --- | --- | --- |
| `x`, `y` | 0 | Move the layer by this much. |
| `rotate` | 0 | Degrees, clockwise. |
| `scale` | 1 | A number, or `[scaleX, scaleY]`. |
| `pivot` | see below | `[px, py]`: the point rotation and scaling happen around, in the layer's own coordinates. |
| `opacity` | 1 | 0 (invisible) to 1. |
| `visible` | true | `false` hides it (a state can turn it on). |
| `blend` | `normal` | `normal`, `add` (glow), `screen`, or `multiply`. |

Order of transforms: move by `x,y`, then rotate and scale around the pivot. The default pivot is the layer's own center for shapes, and the top-left corner for `image`, `text` and `group`. A layer's transform applies to everything inside a group, and opacity multiplies down through groups.

### Layer types

- **`group`**: `children` (a list of layers). Moves, rotates and fades its children together. Use it for "the head" or "both eyes".
- **`rect`**: `w`, `h`, optional `r` (corner radius), drawn from `0,0` (use `x`/`y` to place it).
- **`circle`**: `cx`, `cy`, `r`.
- **`ellipse`**: `cx`, `cy`, `rx`, `ry`.
- **`path`**: `d` (SVG path data), optional `lineCap` of `round`, `butt` or `square`. Allowed commands: `M L H V C Q A Z`, in capitals (absolute) or lower case (relative). No `S`, `T`, or anything else.
- **`polygon`**: `points`, a list of `[x, y]` (at least 3).
- **`text`**: `text`, `size`, optional `fill`, `align` (`start`, `middle`, `end`) and `weight` (`normal`, `bold`). Drawn in the system sans font with its baseline at `0,0`; place it with `x`/`y`.
- **`image`**: `asset` (a name from `assets`), `w`, `h`, optional `frame`, `pixelated` and `tint`. See below.
- **`pixels`**: pixel art written as text. See below.

Shapes (`rect`, `circle`, `ellipse`, `path`, `polygon`) take `fill`, `stroke` and `strokeWidth`. With neither `fill` nor `stroke`, a shape draws nothing, so give every shape at least one. (Paths with only a `stroke` are open lines, like a tail or whiskers.)

### Gradients

`fill` and `stroke` can also be a gradient instead of a color:

```json
{ "linear": [x1, y1, x2, y2], "stops": [[0, "@body"], [1, "#000000"]] }
{ "radial": [cx, cy, r],      "stops": [[0, "#ffffff"], [1, "#ffffff00"]] }
```

Stops are `[position from 0 to 1, color]`, at least two. Gradients cannot be animated by a track (but a track can switch a layer between plain colors).

### Pixel art: `pixels`

```json
{
  "id": "ghost", "type": "pixels", "pixel": 6,
  "colors": { "X": "#1d2430", "@": "@body" },
  "grid": [
    ".XXXX.",
    "X@@@@X",
    ".XXXX."
  ]
}
```

- Each text row is one row of pixels; all rows must be the same length.
- `.` and a space are transparent. Every other character must appear in `colors`, and each key in `colors` is exactly one character.
- `pixel` is how many canvas units one pixel is wide (default 1).
- For animation, replace `grid` with `frames`: a list of grids, all the same size. The `frame` property (set in `set` or animated by a track) picks which one, counting from 0.
- Always drawn crisp, never smoothed.
- At most 256 by 256 pixels and 64 frames.

### Pictures: `image` (zip only)

Put PNG files in the zip and list them in `assets`:

```json
"assets": { "pip": { "src": "art/pip.png", "frameWidth": 64, "frameHeight": 64 } },
"layers": [ { "id": "pip", "type": "image", "asset": "pip", "w": 120, "h": 120, "frame": 0, "tint": "@body" } ]
```

- `src` is a relative path inside the zip. No `..`, no leading `/`, no web addresses, and it must end in `.png`.
- Add `frameWidth` and `frameHeight` to turn the picture into a **sprite sheet**: frames are numbered from 0, left to right then top to bottom. `frame` on the layer picks one.
- `pixelated: true` scales with hard edges (good for pixel art PNGs); otherwise scaling is smooth.
- `tint` multiplies the picture by a color. Draw the art in grayscale (white = full color, gray = shade) and the tint makes it recolorable through the palette.

## States and animation

```json
"states": {
  "idle": { "tracks": [ { "layer": "body", "prop": "y", "keys": [[0, 0], [1.6, -3], [3.2, 0]] } ] },
  "speaking": {
    "transition": 0.1,
    "tracks": [ { "layer": "body", "prop": "y", "keys": [[0, 0], [0.2, -2], [0.4, 0]] } ],
    "bind": [ { "layer": "mouth", "prop": "scaleY", "input": "level", "from": [0, 1], "to": [1, 3] } ],
    "set": { "eyes": { "fill": "@light" } }
  }
}
```

The five states are `idle`, `listening`, `thinking`, `speaking` and `error`. A state never has to repeat the whole drawing: **it only changes what it lists**. Everything else stays as the layer definition says.

Missing states fall back: `listening` and `thinking` and `error` use `idle`; `speaking` uses `listening`, then `idle`. A character is valid with only `idle`, but it gets a warning if `error` is missing.

### `set`: fixed changes while in this state

`"set": { "layerId": { "prop": value } }`. Use it for "red eyes in the error state" or "show the mouth only while speaking".

### `tracks`: keyframe animation

A track animates one property of one layer:

| Field | Meaning |
| --- | --- |
| `layer`, `prop` | Which layer and which property. |
| `keys` | `[[seconds, value], ...]` in increasing time order, at most 64. |
| `loop` | `true` (default) repeats after the last key's time; `false` holds the last value. |
| `ease` | `linear`, `in`, `out`, `inOut` (default, smooth), or `step` (jump at the next key). |

Properties you can animate: `x`, `y`, `rotate`, `scale` (both axes), `scaleX`, `scaleY`, `opacity`, `frame`, `fill`, `stroke`, `visible`, and the shape sizes `r`, `w`, `h`, `rx`, `ry`.

- Numbers blend smoothly between keys using the ease.
- `fill` and `stroke` take plain colors (including `@slot`) and blend in RGB. Blending uses the current palette, so recolored characters animate correctly.
- `frame` and `visible` never blend: they hold the value of the last key passed. (`frame` is always a whole number.)
- A loop only looks seamless if the first and last key have the same value.
- A track's value replaces the layer's own value for that property while the state is active. To make a layer wobble around where it sits, key its `x` or `y` relative to the layer's own setting (the track value is what is used, not an offset).

### `bind`: motion driven by live input

A bind connects a property to a live number, mapped in a straight line from a range to a range:

`{ "layer": "mouth", "prop": "scaleY", "input": "level", "from": [0, 1], "to": [1, 3] }` means "when level is 0 the mouth is scaled 1, when level is 1 it is scaled 3."

- `input` is `level` or `time`.
  - `level` is 0 to 1. The app supplies it: microphone loudness while listening, speech loudness while speaking.
  - `time` is seconds since the state started.
- The input is clamped to the `from` range by default. Add `"clamp": false` to extrapolate (useful with `time`).
- Only numeric properties can be bound (not `fill`, `stroke`, `visible`).
- How it combines with the track (or the layer's own value): for `x`, `y`, `rotate` the bind is **added**. For `scale`, `scaleX`, `scaleY` and `opacity` it is **multiplied**. For anything else it **replaces** the value.

### `waves`: repeating motion

A wave makes a property swing back and forth forever, with no keyframes. It is how the built-in Robot, Drone and Orb move: bobbing, breathing, blinking and glowing are all waves.

`{ "layer": "body", "prop": "y", "period": 3, "amp": 2 }` means "move up and down 2 units, once every 3 seconds".

| Field | Default | Meaning |
| --- | --- | --- |
| `layer`, `prop` | required | Which layer and which numeric property: `x`, `y`, `rotate`, `scale`, `scaleX`, `scaleY`, `opacity`, `frame`, `r`, `w`, `h`, `rx`, `ry` (not colors or `visible`). |
| `period` | required | Seconds for one full cycle. More than 0, at most 600. |
| `shape` | `sin` | `sin` (smooth), `triangle` (linear back and forth), `square` (jumps between two values), `saw` (rises, then jumps back), or `pulse`. |
| `amp` | 1 | How far it swings from the middle. Negative flips it. |
| `offset` | 1 for `scale`, `scaleX`, `scaleY` and `opacity`, otherwise 0 | The middle value. |
| `phase` | 0 | Start later, measured in periods: `0.25` starts a quarter cycle in, `0.5` is exactly opposite. |
| `duty` | 0.1 | `pulse` only: the fraction of the period the pulse lasts. |
| `by` | none | `level`: the swing is `amp` times the voice level (still when silent). `inverseLevel`: `amp` times (1 minus level). |

- Every shape swings between `offset - amp` and `offset + amp`, except `pulse`, which sits at 0 and makes a single smooth bump up to 1 at the start of each period, lasting `duty` of it (so `amp` is the height of the bump). It is meant for blinks.
- Waves are applied after tracks and before binds, and combine like binds: for `x`, `y` and `rotate` the wave is **added**; for `scale`, `scaleX`, `scaleY` and `opacity` it is **multiplied** in (which is why their default `offset` is 1, so `amp: 0.05` means "5 percent"); for `r`, `w`, `h`, `rx`, `ry` and `frame` it **replaces** the value.
- Time is seconds since the state started, like `time` binds. A state can have up to 200 waves.

Four recipes:

```json
{ "layer": "body", "prop": "y", "period": 3.5, "amp": 2 }
```
**Bob.** Floats up and down 2 units every 3.5 seconds.

```json
{ "layer": "body", "prop": "scale", "period": 4, "amp": 0.03 }
```
**Breathe.** Grows and shrinks 3 percent every 4 seconds.

```json
{ "layer": "eyes", "prop": "scaleY", "shape": "pulse", "period": 3.6, "duty": 0.04, "offset": 1, "amp": -0.9 }
```
**Blink.** Once every 3.6 seconds the eyes squash to 10 percent height for a moment (`pulse` goes 0 to 1 to 0, `amp` of -0.9 turns that into 1 to 0.1 to 1).

```json
{ "layer": "mouth", "prop": "scaleY", "period": 0.25, "offset": 1, "amp": 0.6, "by": "level" }
```
**Talk with the voice.** The mouth flaps four times a second, by up to 60 percent of its height when the voice is loud, and sits still when it is silent. Combine it with a `bind` on the same prop to also open the mouth wider with loudness (the two multiply). Keep `amp` below the `offset` when `by` is used on a scale, or the shape would flip upside down.

The built-in characters are written this way: see [`examples/builtin-robot.json`](examples/builtin-robot.json), [`builtin-drone.json`](examples/builtin-drone.json) and [`builtin-orb.json`](examples/builtin-orb.json), and use them as templates.

### `transition`

Per state, optional: how many seconds to cross-fade from the previous state when entering this one (default 0.2, 0 to 10).

### Order of evaluation

For each layer: the layer's own values, then the state's `set`, then its `tracks`, then its `waves`, then its `bind`s. Colors resolve against the current palette last.

## Limits

These keep characters safe and smooth on a 2014 tablet. Breaking one is an **error**.

- No scripts, no URLs, no external references. A `src` is a relative path inside the zip.
- `character.json` is at most 1 MB. The zip is at most 8 MB in total (including when unpacked), with at most 64 files.
- Each PNG is at most 2048 by 2048 pixels and 4 MB. At most 32 assets.
- At most 300 layers in total (nested ones count), groups nested at most 8 deep.
- At most 200 tracks per state and 64 keys per track.
- `pixels` grids at most 256 by 256, at most 64 frames.
- Path `d` at most 20,000 characters.
- Canvas width and height between 16 and 2048.
- Unknown layer `type`, track `prop` or bind `input` is an error.
- Zips must be plain: no zip64, no encryption, only stored or deflate compression.

**Warnings** (the file still works): unknown extra fields, no `error` state, a palette color nothing uses, a layer that can never be seen, and more than 150 layers (may be slow on older tablets).

## Checking a file

```
node sdk/tools/validate.mjs my-character.json
node sdk/tools/validate.mjs my-character.lhchar
node sdk/tools/validate.mjs my-character-folder      # as if packed
node sdk/tools/pack.mjs my-character-folder my-character.lhchar
```

`pack.mjs` runs the same checks (including the PNG files), refuses to write anything if there is an error, and otherwise writes a `.lhchar` holding only `character.json` and the PNGs it uses.

Each problem is shown with a JSON path such as `/layers/3/fill`, which is the 4th layer's `fill`. The exit code is 1 if there is any error. The previewer runs the same checks.

## For implementers

[`lib/character.js`](lib/character.js) is the reference implementation (parse, validate, evaluate) and is written so a Kotlin renderer can be ported from it directly. `evaluate(char, stateName, t, inputs, palette)` returns each layer's own resolved values; the renderer composes the group transforms and draws. [`character.schema.json`](character.schema.json) is a JSON Schema (draft 2020-12) for the structure; the validator additionally checks cross-references (layer ids, palette slots, assets) and limits.

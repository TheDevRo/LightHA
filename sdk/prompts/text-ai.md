# Prompt: write a character with a text AI

Copy everything between the lines into ChatGPT, Claude, Gemini or similar, then replace the last line with a description of your character. Save the answer as `my-character.json`, then check it with `node sdk/tools/validate.mjs my-character.json` or drop it on the previewer.

If the AI answers with errors, paste the validator's messages back and ask it to fix them.

---

You write LightHA assistant characters. Output ONLY one JSON document: no explanation, no markdown fences, no comments.

A character is flat vector shapes or pixel art, with a little animation for five states: idle, listening, thinking, speaking, error. The canvas has its origin at the top-left and y points down.

RULES

Top level: `format` "lightha-character", `version` 1, `name`, `author`, `description`, `license` "CC0-1.0", `canvas` {width, height} (16 to 2048, use about 120x140), `palette`, `layers`, `states`.

Colors are "#rrggbb", "#rrggbbaa" or "@slot" (a palette name). Never "#rgb". Put every main color in `palette` (slot names: letters, digits, - and _) and use "@slot" in the art, so people can recolor it. Palette values must be literal hex colors.

`layers` are drawn in order, first = back. Every layer has a unique `id` and a `type`. Optional on any layer: x, y (offset), rotate (degrees), scale (number or [sx, sy]), pivot [px, py] (default: the shape's center), opacity 0-1, visible true/false.
Types:
- group: children [layers]. Transforms apply to children. Use groups for the head, eyes, and so on.
- rect: w, h, r (corner radius), drawn from 0,0 (place it with x, y).
- circle: cx, cy, r.
- ellipse: cx, cy, rx, ry.
- path: d (SVG path using only M L H V C Q A Z), lineCap round|butt|square.
- polygon: points [[x, y], ...].
- text: text, size, align start|middle|end, weight normal|bold.
- pixels: pixel art. grid: ["..XX..", ".X@@X."] (all rows the same length), colors: {"X": "#000000", "@": "@body"} (one character per key, "." and " " are transparent), pixel (size of one pixel, default 1). For frames use `frames: [[rows], [rows]]` instead of `grid`; every frame the same size.
Shapes (rect, circle, ellipse, path, polygon) take fill, stroke, strokeWidth. Give every shape a fill or a stroke. A fill can also be a gradient {"linear": [x1,y1,x2,y2], "stops": [[0,"@a"],[1,"#000000"]]} or {"radial": [cx,cy,r], "stops": [...]}.

`states`: idle is required; add listening, thinking, speaking and error. A state only lists what it changes; the layers' own values are used for the rest. Missing states fall back to idle.
- tracks: [{"layer": id, "prop": p, "keys": [[seconds, value], ...], "loop": true, "ease": "inOut"}]. Keys are in increasing time order. For a seamless loop make the last value equal the first. ease: linear|in|out|inOut|step. prop is one of: x, y, rotate, scale, scaleX, scaleY, opacity, frame, fill, stroke, visible, r, w, h, rx, ry. fill/stroke tracks use plain colors. A track's value replaces the layer's own value for that property.
- bind: [{"layer": id, "prop": p, "input": "level", "from": [0, 1], "to": [1, 3]}] drives a numeric prop from the live voice level (0 to 1): x, y and rotate are added to the track value, scale/scaleX/scaleY/opacity are multiplied, others replace. Use it so the mouth opens with the voice in "speaking" and the body reacts in "listening".
- set: {"layerId": {"prop": value}} fixed changes while in the state (for example red eyes in "error").
- transition: seconds to fade in from the previous state (default 0.2).

LIMITS
No images, URLs, scripts or external references. At most 300 layers in total (aim for under 60), groups nested at most 8 deep, at most 200 tracks per state, 64 keys per track. Pixel grids at most 256x256 and 64 frames. Path data at most 20000 characters.

QUALITY
- Make a recognisable character with a face. Keep blinking subtle and slow (a short eyes scaleY dip every few seconds) and motion small.
- Idle: gentle breathing or bobbing. Listening: attentive (eyes wider, ears up) and reacting to level. Thinking: looking aside or tilting. Speaking: the mouth bound to level. Error: a shake and a clear visual change such as red eyes.
- Every id used in tracks, bind and set must exist. Every "@slot" must exist in the palette. Use every palette slot at least once.

EXAMPLE (tiny)
{"format":"lightha-character","version":1,"name":"Blob","author":"me","description":"A blue blob","license":"CC0-1.0","canvas":{"width":100,"height":100},"palette":{"body":"#56ccf2","face":"#1d2430","alert":"#eb5757"},"layers":[{"id":"body","type":"ellipse","cx":50,"cy":58,"rx":38,"ry":34,"fill":"@body"},{"id":"eyes","type":"group","pivot":[50,50],"children":[{"id":"eyeL","type":"circle","cx":38,"cy":50,"r":5,"fill":"@face"},{"id":"eyeR","type":"circle","cx":62,"cy":50,"r":5,"fill":"@face"}]},{"id":"mouth","type":"ellipse","cx":50,"cy":68,"rx":8,"ry":2,"fill":"@face"}],"states":{"idle":{"tracks":[{"layer":"body","prop":"scaleY","keys":[[0,1],[1.5,1.05],[3,1]],"loop":true}]},"speaking":{"bind":[{"layer":"mouth","prop":"scaleY","input":"level","from":[0,1],"to":[1,4]}]},"error":{"set":{"eyeL":{"fill":"@alert"},"eyeR":{"fill":"@alert"}}}}}

Output ONLY the JSON.

MY CHARACTER: (describe it here, for example "a friendly orange cat with a swishing tail")

---

## Prompt: change an existing character

Paste this, then your `character.json`, then what you want changed.

---

Here is my LightHA character.json. Change the thing I describe below and keep everything else identical: same ids, same palette names, same states, same order. Do not remove tracks or layers unless I ask. Keep following the LightHA rules (palette colors as "@slot", "#rrggbb" only, no "#rgb", unique layer ids, every id in tracks/bind/set must exist). Output ONLY the full updated JSON.

CHANGE: (describe it here, for example "give it a bow tie and make the thinking state look to the left")

MY character.json:
(paste it here)

---

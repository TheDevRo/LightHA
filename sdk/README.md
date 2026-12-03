# LightHA Character SDK (preview)

Design your own animated assistant character for LightHA. A character is a small JSON file (or a zip with pictures) that describes what to draw and how it moves in each state: **idle, listening, thinking, speaking, error**. It can use flat shapes, pixel art, PNG pictures or sprite sheets, recolorable parts, keyframe animation, and motion driven by the voice level.

> **Preview.** This toolkit is separate from the app. Importing a character into LightHA is a later step; for now you can design, preview and validate one.

| What | Where |
| --- | --- |
| Format reference (written for humans) | [FORMAT.md](FORMAT.md) |
| JSON Schema | [character.schema.json](character.schema.json) |
| Previewer (open in a browser) | [player/index.html](player/index.html) |
| Validator (command line) | [tools/validate.mjs](tools/validate.mjs) |
| Reference library (parse, validate, evaluate) | [lib/character.js](lib/character.js) |
| Prompts for text and image AIs | [prompts/](prompts/) |
| Examples | [examples/](examples/): `robot`, `cat`, `pixel-ghost` |

No installs, no build, no network: there are no dependencies. You need a browser, and [Node.js](https://nodejs.org) 20 or newer for the validator and tests.

## Quick start (5 minutes)

1. **Preview an example.** Browsers will not load a page's scripts when it is opened straight from a file, so serve the folder:

   ```
   cd sdk
   python3 -m http.server 8000     # or: npx serve
   ```

   Open <http://localhost:8000/player/>. Pick an example, press the state buttons or **Cycle**, drag the **level** slider (or tick **Fake voice**) and change colors with the pickers.

2. **Copy an example and change it.** Copy `examples/robot.json` to `my-character.json`, then edit a color in `palette` or a number in a layer. Drop the file on the previewer (or choose it with the file button) to see the change.

3. **Check it:**

   ```
   node sdk/tools/validate.mjs my-character.json
   ```

   It prints each problem with a path like `/layers/3/fill` and exits with code 1 on any error. Warnings (for example a palette color nothing uses) do not fail.

## Make one with AI

- **Shapes or pixel art (text AI).** Open [prompts/text-ai.md](prompts/text-ai.md), paste the prompt into ChatGPT, Claude or Gemini, add your description ("a friendly orange cat") and save the reply as `my-character.json`. Paste validator errors back to the AI to fix them. The same file has a second prompt for changing an existing character.
- **Pictures (image AI).** [prompts/image-ai.md](prompts/image-ai.md) explains how to get a usable sprite sheet from an image generator, how to make a recolorable grayscale version, and has the prompt that writes the matching `character.json`. Pack the JSON and the PNG into a zip named `my-character.lhchar` (a plain zip; `character.json` must be at the top level).

## Packing pictures

A character with PNG art is a `.lhchar` zip:

```
my-character.lhchar
  character.json
  sheet.png
```

Reference the picture as `"src": "sheet.png"` in `assets`. Open the zip in the previewer or run the validator on it. Limits: 2048 x 2048 pixels and 4 MB per PNG, 8 MB per zip.

## Tests

```
node --test sdk/test/
```

The same command and the validator on every example run in CI for any change under `sdk/`.

## License

The SDK is part of LightHA and shares its license. The example characters are CC0-1.0.

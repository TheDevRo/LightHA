# LightHA Character SDK (preview)

Design your own animated assistant character for LightHA. A character is a small JSON file (or a zip with pictures) that describes what to draw and how it moves in each state: **idle, listening, thinking, speaking, error**. It can use flat shapes, pixel art, PNG pictures or sprite sheets, recolorable parts, keyframe animation, and motion driven by the voice level.

> **Preview.** This toolkit is separate from the app. Importing a character into LightHA is a later step; for now you can design, preview and validate one.

| What | Where |
| --- | --- |
| Format reference (written for humans) | [FORMAT.md](FORMAT.md) |
| JSON Schema | [character.schema.json](character.schema.json) |
| Previewer (open in a browser) | [player/index.html](player/index.html) |
| Validator (command line; files, `.lhchar` and folders) | [tools/validate.mjs](tools/validate.mjs) |
| Pack a folder into a `.lhchar` | [tools/pack.mjs](tools/pack.mjs) |
| Example sprite sheet generator | [tools/make-example-sheet.mjs](tools/make-example-sheet.mjs) |
| Reference library (parse, validate, evaluate) | [lib/character.js](lib/character.js) |
| Prompts for text and image AIs | [prompts/](prompts/) |
| Examples | [examples/](examples/): `builtin-robot`, `builtin-drone`, `builtin-orb` (the app's own characters), `robot`, `cat`, `pixel-ghost`, `sprite-blob` (a sprite sheet, as a folder and a `.lhchar`) |

No installs, no build, no network: there are no dependencies. You need a browser, and [Node.js](https://nodejs.org) 20 or newer for the command line tools and tests.

## Three ways to make a character

1. **Describe it to a text AI, get JSON.** Paste [prompts/text-ai.md](prompts/text-ai.md) into ChatGPT, Claude or Gemini, describe your character (add "move like the built-in robot" to get the app's own way of moving) and save the reply as `my-character.json`. Paste validator errors back to the AI to fix them.
2. **Draw or generate a sprite sheet, put it in a folder, pack it.** Make a grid of frames (see [prompts/image-ai.md](prompts/image-ai.md)), put `sheet.png` and a `character.json` in a folder, then `node sdk/tools/pack.mjs my-folder my-character.lhchar`. `examples/sprite-blob/` is a complete folder; `node sdk/tools/make-example-sheet.mjs` shows how its sheet is drawn.
3. **Start from a built-in and edit it.** Copy `examples/builtin-robot.json`, `builtin-drone.json` or `builtin-orb.json` (the app's Robot, Drone and Orb as SDK files, moved by the same sine waves) and change shapes, colors and numbers. See the `waves` section of [FORMAT.md](FORMAT.md).

## Quick start (5 minutes)

1. **Preview an example.** Browsers will not load a page's scripts when it is opened straight from a file, so serve the folder:

   ```
   cd sdk
   python3 -m http.server 8000     # or: npx serve
   ```

   Open <http://localhost:8000/player/>. Pick an example, press the state buttons or **Cycle**, drag the **level** slider (or tick **Fake voice**) and change colors with the pickers.

2. **Copy an example and change it.** Copy `examples/builtin-robot.json` to `my-character.json`, then edit a color in `palette` or a number in a layer. Drop the file on the previewer (or choose it with the file button) to see the change.

3. **Check it:**

   ```
   node sdk/tools/validate.mjs my-character.json
   ```

   It prints each problem with a path like `/layers/3/fill` and exits with code 1 on any error. Warnings (for example a palette color nothing uses) do not fail.

## Getting it onto a tablet

In the LightHA app: **Settings > Voice > Assistant character > Import**, then pick the `.json` or `.lhchar` file or paste a link to one. You can also send it from Home Assistant with the `command_character` action. The exact action and its fields are described in the app's README, section [Custom characters](../README.md#custom-characters).

## Make one with AI

- **Shapes or pixel art (text AI).** Open [prompts/text-ai.md](prompts/text-ai.md), paste the prompt, add your description ("a friendly orange cat") and save the reply as `my-character.json`. The same file has a second prompt for changing an existing character.
- **Pictures (image AI).** [prompts/image-ai.md](prompts/image-ai.md) explains how to get a usable sprite sheet from an image generator, how to make a recolorable grayscale version, and has the prompt that writes the matching `character.json`. Then pack the folder with `pack.mjs`.

## Packing pictures

A character with PNG art is a `.lhchar` zip:

```
my-character.lhchar
  character.json
  sheet.png
```

Reference the picture as `"src": "sheet.png"` in `assets`. Keep the files in a folder and run `node sdk/tools/pack.mjs my-folder my-character.lhchar`; it checks everything first and refuses to write a broken file. Open the result in the previewer or run the validator on it (or on the folder). Limits: 2048 x 2048 pixels and 4 MB per PNG, 8 MB per zip.

## Tests

```
node --test sdk/test/
```

The same command and the validator on every example run in CI for any change under `sdk/`.

## License

The SDK is part of LightHA and shares its license. The example characters are CC0-1.0.

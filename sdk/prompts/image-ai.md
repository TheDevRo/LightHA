# Make a character from AI-generated pictures

Image AIs (ChatGPT images, Midjourney, Gemini, Stable Diffusion and others) can draw a character, but they draw one still picture at a time. The trick is to ask for a small **sprite sheet** (a grid of pictures), pack it in a `.lhchar` zip, and let a text AI write the `character.json` that points at it.

**Honest note:** AI images drift. The character's face, colors and proportions change a little between frames, and the grid is rarely perfectly even. The fewer frames you ask for and the more you let `tracks` do the motion (bobbing, tilting, squashing, pulsing), the better it looks. One good picture per state, or even one picture for all states, usually beats a long animation.

## 1. Ask the image AI for a sheet

Copy this, adjusting the character description:

---

Create a sprite sheet for an animated assistant character: [describe the character, for example "a cute round robot with a screen face and big blue eyes, flat vector style"].

Layout rules, please follow exactly:
- ONE character only, the same character in every cell, same size, same position, same pose framing, centred in its cell, facing the viewer.
- A grid of 4 columns by 5 rows, all cells the same size, with no gaps, no borders, no labels and no text.
- Each row is one state, left to right is a small change of expression:
  - Row 1: idle (calm, eyes open, the last frame blinking)
  - Row 2: listening (alert, eyes wide, leaning in a little)
  - Row 3: thinking (looking up and aside)
  - Row 4: speaking (mouth closed, small, open, wide open)
  - Row 5: error (confused or sad, eyes dim)
- Plain, solid, single-colour background (or transparent if you can), with no shadows on the background and no scenery. The character must not touch the cell edges.
- Same art style, same colours and same line weight in every cell.

---

Tips:
- Fewer frames is fine: 4 columns by 1 row (just idle, listening, thinking, speaking) works. Use a sheet that is a **square-ish multiple** of the cell size, for example 4 cells of 256 px.
- Ask for a **transparent** background if the tool supports it. Otherwise ask for one flat color that is not in the character (such as pure green) and remove it in any image editor (or a "remove background" website) before the next step.
- Save as **PNG**. The limits are 2048 by 2048 pixels and 4 MB per picture. Shrink it if needed; 1024 by 1280 (4 by 5 cells of 256) is plenty.
- Crop so every cell is exactly the same size. If the AI gave you an uneven grid, crop each cell to the same size in an image editor and paste them into a fresh sheet.

## 2. Optional: a tintable (recolorable) version

If you want the user to be able to recolor the character from the palette:

1. Ask the image AI (or an editor) for the same sheet in **grayscale**: "the same sheet in neutral grey, white for the lightest areas, no color at all".
2. In the `character.json`, set `"tint": "@body"` on the image layer. The picture is multiplied by that color, so white becomes the full color and gray becomes a darker shade of it.
3. Add the `@body` slot to `palette`. Anything that should stay a fixed color (eyes, for example) can be a separate image layer with no tint.

## 3. Pack it

Make a zip with `character.json` at the **top level** and your PNG next to it (or in a folder, referenced by relative path). Name it `my-character.lhchar` (a plain zip). Reference the PNG as `"src": "sheet.png"`.

## 4. Ask a text AI for the character.json

Paste the whole of [text-ai.md](text-ai.md) into a chat AI first, then follow it with this, filled in. (Or, with a shorter chat, paste only this and attach the format rules from [FORMAT.md](../FORMAT.md).)

---

Write the LightHA character.json (output ONLY the JSON) for a sprite sheet, using an `image` layer instead of drawing shapes.

The picture: file `sheet.png`, [WIDTH]x[HEIGHT] pixels, cells of [CELL W]x[CELL H] pixels, [COLUMNS] columns by [ROWS] rows. Frames are numbered from 0, left to right then top to bottom. Row 1 (frames 0-3) is idle, row 2 (frames 4-7) is listening, row 3 (8-11) thinking, row 4 (12-15) speaking, row 5 (16-19) error.

Use:
- `assets`: {"sheet": {"src": "sheet.png", "frameWidth": [CELL W], "frameHeight": [CELL H]}}
- ONE image layer with id "art", asset "sheet", w and h set to the canvas size (canvas [CANVAS W] x [CANVAS H], matching the cell's proportions), `pixelated` false [or true for pixel-art style], and tint "@body" only if the sheet is grayscale (add a palette slot "body").
- In each state, a `frame` track on layer "art" that steps through that row's frames slowly (about 0.4 to 1 second per frame, loop true; `frame` is always stepped). Keep idle mostly on its first frame with a short blink on the last.
- Speaking: step the mouth frames fast (about 0.15 s per frame) AND bind the "art" layer's scaleY to input "level" (from [0,1] to [1,1.06]) so it pulses with the voice.
- Motion from tracks instead of frames: a slow y bob in idle, a small rotate wobble in thinking, a quick x shake in error.
- A palette (even a single colour) so it can be recoloured only if tinting.

Remember: colors are "#rrggbb" or "@slot", every layer has a unique id, and only the properties x, y, rotate, scale, scaleX, scaleY, opacity, frame, fill, stroke, visible, r, w, h, rx, ry can be animated.

---

Then check it: `node sdk/tools/validate.mjs my-character.lhchar` and open it in the previewer. The validator tells you if the PNG is too big or the file name is wrong.

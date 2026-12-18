# Winter Edition generative art

## What

Five new animated styles in `app/src/main/resources/web/art.html`, one per theme. They are added
to the app only. On a frame they show up as chips on the phone page, and the owner picks them there.
No frame's config is changed.

| Theme | id | Name | Picture |
|---|---|---|---|
| Snow | `snowfall` | Snowfall | Night sky over flat hills with pine silhouettes; three depth layers of snow sway down at different speeds |
| Winter | `crystal` | Snow Crystal | One large six-fold snowflake grown from the seed (different every time), turning slowly and frosting outward |
| Hearth | `hearth` | Hearth | Stylised flat flames flickering over logs, a pulsing warm glow, embers drifting up |
| Woodland creatures | `woodland` | Woodland | Layered fir bands at dusk under a moon; a geometric fox trots across leaving prints, a rabbit hops, an owl blinks |
| Christmas | `treelights` | Tree Lights | A tree of stacked flat triangles with string lights twinkling in seeded patterns, a star, swaying baubles |

The look matches the existing set: flat, graphic, mid-century poster colour. Each style has its own
small set of themed palettes, chosen by seed. Every piece is deterministic for its seed, as the
existing styles are, so a kept still replays the same picture.

## Constraints

- **The frame's browser is 2013-era.** Code is ES5: `var`, no arrow functions, no `const`/`let`,
  no template strings.
- **Cost.** Each draw call costs time on the frame's slow canvas. A style's per-frame call count must
  stay within what the existing styles already do (measured, below). Things that are slow there are
  avoided per frame: no `shadowBlur`, no `filter`, and gradients are built once, not every frame.
  Same-coloured shapes are batched into one path, using `Buckets`/`fillDots` where they fit.
- **Ids are `[a-z0-9]{1,20}`.** `WallSources` rejects anything else, and the frame's comma-joined
  `artStyles` must stay within 200 characters with every id included.

## Testing

`app/src/test/web/art-styles.test.mjs`, run with `node --test`, no dependencies. It runs the
shipped `art.html` script in a `vm` context with a recording stand-in for the canvas and a
hand-driven clock. For each winter style it checks:

- The style is registered, and `?style=<id>` really selects it (`ART_CURRENT.id`). Otherwise an
  unknown id would silently fall back to a random style and the test would check the wrong one.
- It draws 90 frames, then resumes after a one-hour jump, without throwing. No canvas call
  receives `NaN` or an infinite number.
- The same seed records the same calls; a different seed records different ones.
- Its heaviest frame makes no more canvas calls than the heaviest frame of the existing twelve
  styles. That ceiling is measured, not invented.

It also checks the whole registry: every id matches `[a-z0-9]{1,20}`, and all ids joined by commas
fit in 200 characters.

By eye: each style is rendered in headless Chrome at a few seeds and checked, then on the frame once
the APK is installed.

## Not changing

The existing twelve styles, the phone page (it reads `window.ART_STYLES`), and the frame-side Java.
The README's style count and blurb are updated.

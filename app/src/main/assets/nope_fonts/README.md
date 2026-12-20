# Custom Fonts

Drop any `.ttf` or `.otf` font files into this folder (`app/src/main/assets/nope_fonts/`).

The app automatically discovers bundled fonts at runtime in the Quotes editor and renders them directly onto the home screen widget via `Typeface.createFromAsset`.

Included starter fonts (SIL Open Font License):
- `PlayfairDisplay-Italic.ttf` — editorial italic serif (default)
- `SpaceGrotesk-Regular.ttf` — clean geometric sans-serif
- `JetBrainsMono-Regular.ttf` — crisp monospace

If a selected font file is removed or fails to load, the renderer automatically falls back to a system `Typeface`.

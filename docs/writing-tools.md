# Writing tools

Long-press **Pen** or **Highlighter** to preview a stroke and change its color
or size. The star at the top right pins or unpins the active color. Its fill
and the toolbar swatches show the result. A full palette holds 12 favorites.

Open **Stroke settings** to choose Regular or Magic. The wand appears only in
Magic mode. The preview keeps the same curve and uses simulated pressure.
Thin strokes are enlarged to keep the preview readable. Pen offers line style
above width behavior. Choose **Pressure** (pen default) or **Fixed width**.
Either works with Regular or [Magic](magic-pen.md) and with Continuous,
Dashed or Dotted lines. Changes apply to the next stroke. Fixed width
uses the selected diameter throughout each mark, even as pressure varies.

Tap **Highlighter** after Eraser to highlight. Long-press it to adjust its
own size or choose a preset, a pinned or recent color, or a custom color
using sliders or a hex value. It starts at size 80 in yellow. It always draws
continuous marks. Regular and Fixed width are the defaults.
Magic and Pressure are independent from the pen. Recognized shapes keep
the highlight color and use average pressure in Pressure mode. The pen keeps
its own settings. A single highlight uses multiply blending at alpha 127/255
so retracing within that stroke does not darken it. Lifting the stylus and
making another pass builds up color.

The toolbar swatches follow the active drawing tool. Pen and Highlighter share
pins and recent colors, but each remembers its own selection. Highlighting keeps
the same opacity for all colors. When editing text or recoloring a lasso
selection, color taps still apply to that content first. New drawing tools
declare a color target in `InkTool` and map it to their own selected color in
`PenColorState`.

The pen and both eraser sizes are [per note](persistent-tool-sizes.md).
Width behavior and highlighter settings are global, like pen mode and line
style. Editor preferences write version 6 and read versions 1–6. Older
preferences default to pressure. No note migration is needed.

## Geometry and review

Fixed strokes and highlights use editable physical vectors with constant
or pressure-derived segment widths and the original stylus input attached. Pressure remains available
for provenance. The source brush describes capture and the vector defines
the visible width, color and highlighter flag. This path connects observed
points directly. It does not use continuous AndroidX Ink pressure smoothing.

For Android Studio review, sync from the repository root and run the app
with the XOPP proof Gradle property enabled, or install the separate build
with `./gradlew -PxoppProof=true :app:installDebug`.

1. Vary pressure while drawing adjacent fixed and pressure lines. Repeat
   with a dashed line and a Magic shape. Zoom in to inspect narrow marks.
2. Highlight PDF text, double back before lifting, then make a second pass.
   Compare the live preview to the saved page and check text readability.
3. Partially erase each stroke, undo, duplicate, move the copy, and reopen.
   Check eraser sizes 10, 20 and 100. Very small cuts can be subpixel.
4. Export to [Xournal++](xopp-export.md) and inspect the new marks there.
   App-to-app import with companion metadata also restores source samples.

On the TCL tablet, synthetic stylus input through the app toolbar produced a
fixed line and two rapid highlights. The saved marks retained varying pressure
samples and constant widths. A separate export proof restored both kinds of
mark through the production XOPP exporter and importer. Device rendering
tests checked black text contrast, self-overlap and successive passes.

Physical comfort, large-font and TalkBack review, and desktop appearance of
the new marks remain manual checks.

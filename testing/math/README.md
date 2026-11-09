# Offline formula proof

The Android runtime is built from pinned MathJax **4.1.3**, classic TeX SVG glyph
paths **4.1.3**, and esbuild **0.25.12**. `pnpm-lock.yaml` fixes transitive inputs.
Node/pnpm are build tools only; no package manager runs on Android.

Reproduce from this directory:

```sh
pnpm install --frozen-lockfile --ignore-scripts
node build.mjs
node verify.mjs
```

`build.mjs` statically imports glyph tables, disables runtime loading, and records
all bundled module inputs plus the final SHA-256 in the APK asset manifest. It
fails if speech, menu or chemistry dependencies enter the bundle. Upstream
transitive install dependencies are not evidence that those modules ship.
The JavaScript code is Apache-2.0; the original TeX font glyphs retain the SIL OFL
notice shipped beside the runtime. The original MathJax_Main font's name-table
license identifies SIL OFL 1.1 and its reserved name. No system/network font is
used for formula appearance.

`verify.mjs` executes the actual packaged bundle in a code-generation-disabled
Node VM, with resource-access tripwires and a deadline. This supplements, and
does not replace, Android WebView/IPC/SVG tests.

Android proof commands from the repository root:

```sh
./gradlew :engine:text:assembleDebugAndroidTest :engine:ink:assembleDebugAndroidTest
adb install -r engine/text/build/outputs/apk/androidTest/debug/text-debug-androidTest.apk
adb shell am instrument -w -r -e class com.andyvale.notetaking.engine.text.OfflineMathProofTest,com.andyvale.notetaking.engine.text.MarkdownLayoutProofTest com.andyvale.notetaking.engine.text.test/androidx.test.runner.AndroidJUnitRunner
```

These APKs use isolated **test packages**, not the user's document repository.
They write only invented cache artifacts. The math service is a non-exported,
same-UID private process; it is not an `isolatedProcess` service. Chromium's
renderer is separately sandboxed. Only bounded source/SVG messages cross the
private pipe; there is no arbitrary native JavaScript bridge.

For independent inspection, extract `cache/math-proof` and `cache/markdown-proof`
with `adb exec-out run-as <test-package> tar -cf - ...`. Render the standalone SVGs
with CairoSVG and PDF pages with Poppler; compare their vector appearance with the
native PNGs. With CairoSVG, Pillow and pypdf installed, run:

```sh
python verify_svg.py /path/to/cache/math-proof
python verify_exports.py /path/to/cache/markdown-pdf-workflow
```

These checks inspect ordinary text, vector resources and inactive PDF structures. Do not extract
or commit real notes as fixtures.

See [the threat model and limits](../../docs/typed-text-security.md) and
[the behavior contract](../../docs/typed-text.md).

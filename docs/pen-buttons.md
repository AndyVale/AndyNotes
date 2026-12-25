# Configurable pen buttons — 25 October 2026

## Settings and identification

Library actions are ordered Settings, Import file, New Folder, New Note. They wrap
on compact windows. Settings opens a separate Navigation 3 screen and returns to
the same folder. Its first section configures pen buttons; no unrelated future
options are scaffolded.

Each Android input device has one saved configuration. Connected stylus-capable
inputs are discovered through InputManager with paired lifecycle listeners;
observed stylus events supplement advertised capabilities. Numeric runtime IDs
are not stored. Android descriptors can describe a tablet digitizer shared by
several pens, so those pens share settings. Physical pen serial identity and a
complete button count cannot be inferred reliably from these APIs.

New devices have no app shortcut assignments. **Identify buttons** opens a centered
dialog with a blank 160 dp test area, isolated from the document/Ink surface. Press
and release the lower button over that area, then the upper. Contact is permitted
when hovering alone does not report buttons. A single-button pen can skip the
upper step. A canceled/focus-lost contact is not accepted as a verified release.
The user must explicitly choose **Use these buttons** before assignments are saved.
Cancel changes nothing. Reidentification preserves existing customized actions.

The separate **NoteTaking XOPP proof** installation has its own private
profiles. Enter **Settings → Pen buttons** in that installation and complete
identification there, even when the same pen already works in the original app.
Test from the Pen tool first because the default scope is **Pen only**.

The initial lower binding uses the current Stroke/Regular eraser and its current
independent size. Upper uses Freehand + Inclusive lasso. Both default to **While
held**, **Pen only**. Each observed button can instead choose None, Pen, current
or fixed eraser mode, configurable Lasso, or PDF Text selection; activation can be
Hold or Toggle, and scope can be Pen only or All tools. Existing normal lasso
settings and pen/color/eraser preferences are not overwritten by temporary use.
Additional observed channels are configurable without assuming a two-button pen.

## Input and editing

Button state is separate from tip pressure. The adapter reads touch/hover button
state, generic-motion button press/release, and app-delivered API-34+ stylus key
codes. Key/motion aliases normalize to one channel and repeated key DOWN does not
reactivate a toggle. API 33 retains motion-button support. Mouse buttons are not
pen shortcuts, and a tip-contact primary bit is not learned as a barrel button
without an explicit hover/generic-button observation. Eraser-tool aliases are
not counted again alongside explicit barrel-button bits.

The most recently pressed eligible hold wins, with stable channel order for an
indistinguishable simultaneous press. Releasing returns to another remaining hold
or the underlying tool. Toggle remains selected after release; pressing the same
button again returns to the previous manually selected tool. Another toggle
replaces the previous latch. Toggle state lives in the editor session and survives
page/view recreation; held hardware state is not persisted or restored. Manual
tool choice clears overrides and requires held buttons to release before reuse.
Device removal clears shortcut context. Focus/hover loss deactivates holds and
quarantines the last known pressed mask until a genuine release arrives; returning
with a button still held cannot reactivate it as a fresh press.

A tool edge during contact closes the old Pen/eraser segment at the latest observed
position and continues with the new tool without an ink connector. Historical
samples delivered with a changed-state MOVE are fed to the old segment first.
Each accepted editing segment is one ordinary command/Undo entry. Lasso completion
preserves selection and consumes the rest of that physical contact until tip lift;
it cannot immediately draw or clear the selection. Synthetic transition starts
cannot click selection icons. Shortcut erasing takes priority over selection-box
dragging; shortcut Lasso starts a fresh selection.

Releasing a Hold shortcut restores the underlying tool. A selection stays
available for moving or resizing. A short outside tap with one eligible finger
clears it on lift, using the same tap test as Text. A drag, cancellation or
second finger does not count as a dismissal. With Pen restored, an outside
tap clears the selection without committing a dot, including across pages.
A stroke that moves beyond touch slop keeps all samples from the initial
contact. Tap again with no selection to deliberately write a dot. Deselecting
does not add an Undo step.

Finished pen delivery is asynchronous. A cross-tool transition waits for the
finished SDK capture and its accepted page publication before starting geometry
against that source. Consecutive writing stays on the existing fast path. Deferred
input stores its resolved tool/brush/radius/lasso snapshot and replays in order;
button releases cannot retroactively change queued actions. Page changes discard
old-page queued input. A later hover exit does not discard an already completed
queued gesture. Android cancellation still aborts provisional work, not previously
accepted segments. Shared palm filtering and viewport gestures remain in place.

## Boundaries, persistence and limits

Core contracts expose device metadata, button reports, profiles, scope/mode/actions
and a private preferences repository. Android discovery/normalization, contact
splitting and previews stay in the Ink adapter. Settings and the editor consume
observable state; only device/button transitions reach screen state. No streams,
storage calls or coordinate logging are added to the input path.

`pen-shortcuts-v1.json` is a separate app-private version-1 AtomicFile record.
It retains stable device descriptors, channel identities and mappings, with
bounded reads and retryable write failures. Missing files remain unconfigured;
corrupt files report failure and are not overwritten by opening Settings. Held
states and toggle latches are never stored there. Note schema 5, color preference
version 2, managed assets, PDF output and future Xournal++ exchange are unchanged.
No dependency versions, new permissions, Bluetooth pairing, cloud service,
accessibility service or system key settings are required or changed.

The reference tablet advertises BTN_STYLUS and BTN_STYLUS2. This proves two input
channels are advertised, not which physical button corresponds to either, nor
that firmware delivers every press to an app. The identification dialog verifies
actual delivery. On the TCL reference tablet, the user confirmed both buttons and
the saved record mapped lower to `button:32` and upper to `button:64`. Android
reports the digitizer name `tswt`; this is a system device label, not a verified
physical pen model or documented acronym. Firmware-reserved/system-consumed buttons cannot be recovered by
these app APIs. Distinct HID identities are not guessed to belong to one pen.
If a device reports only an eraser-tool signal, it cannot distinguish a barrel
button from an eraser tip sharing that same signal; bind it only through explicit
identification. Events that Android never delivers cannot be reconstructed.

## Verification

Local model, preference-store, settings UI/ViewModel, library, editor and input
suites, lint and debug assembly passed. Tests cover identification press/release,
cancellation and single-button configuration, persistence/retry/corruption,
independent scope/mode, unknown devices, aliases, hold priority, toggle restoration,
contact splitting and lasso release. Device evidence and remaining physical
acceptance are recorded in [testing](testing.md).

The isolated Ink APK uses synthetic pages only. Continuous Pen → eraser → Pen,
pressing upper during existing writing, holding upper before contact, and hover
exit after a completed queued erase have dedicated tests. No original Study
handwriting is used for destructive testing.

## Sources

- [TCL NXTPAPER 11 Plus specifications](https://www.tcl.com/global/en/tablets/tcl-nxtpaper-11-plus): 4,096 tip-pressure levels, not button-pressure levels.
- [Android MotionEvent button actions](https://developer.android.com/reference/android/view/MotionEvent#ACTION_BUTTON_PRESS): separate generic-motion dispatch and button-state APIs.
- [Android stylus key events](https://developer.android.com/reference/android/view/KeyEvent#KEYCODE_STYLUS_BUTTON_PRIMARY): API 34 button identities; physical ordering is only usual, not guaranteed.
- [Android InputDevice descriptors](https://developer.android.com/reference/android/view/InputDevice#getDescriptor()): persistent settings identity can be shared across logical devices.

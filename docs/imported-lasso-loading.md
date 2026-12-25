# Imported lasso loading fix

Review: 6 November 2026. This fixes the intermittent preparation message when a
lasso move is released on an imported page. It does not change import mapping,
stroke smoothing, source assets, document formats or the approved new-pen quality.

## Cause and change

App-created ink already carried worker-prepared meshes through selection commit.
Native XOPP strokes and graphics did not carry equivalent handles. Their new
source identities consequently looked unprepared at publication, so the editor
started whole-page preparation and could hide the canvas or show page loading.

Selection edits now carry prepared native outlines and graphic handles alongside
meshes and text layouts. Geometry work remains on the selection worker. Geometric
changes use the existing canonical native renderer, so a committed transform
matches later preparation/reopening. Recolor alone may share an immutable outline;
an image/formula move reuses its existing validated appearance with new placement.

Unpublished handles are kept in one pending edit, separate from displayed caches.
They must match both page identity and the exact element object being published.
An unchanged source can be republished while the accepted command reaches the UI
without losing its handoff. Publication consumes the handles; rejected/superseded
edits, page navigation and detachment release them. No independent page cache is
introduced. Paper and unchanged PDF backgrounds retain their prepared resources.

The original XOPP file and embedded source data remain untouched. Element IDs,
physical widths, native opacity, text formatting and asset bytes are preserved;
only the move requested by the user changes document coordinates. There is no
storage migration in this fix.

## Cross-page moves in Scroll pages

A separate flicker occurred when a move changed two visible pages at once.
The source could disappear while its replacement was being prepared. A heavier
destination could also require preparation. A one-stroke transfer reproduced
the gap on the TCL tablet without a repository or a save operation.

The editor now keeps the displayed pair until the visible-page worker has both
replacements for the latest revision. It uses the existing cache and publishes
the two views together. A contact starting during that interval cannot edit
stale content or move the viewport, even if it ends after publication. The
palm filter still passes eligible two-finger taps to Undo. Completing a move
preserves the first tap across the change of editing page within the same
viewport. Explicit navigation continues to reset the sequence. Moving away or
a preparation error returns to ordinary page loading and retry behavior.
A tap can also arrive before the translation worker has returned. Previously
the editing-page change could discard that queued tap. When the session accepts
the move and the two-page refresh starts, the editor now passes queued contacts
through the same palm filter and Undo detector. Editing stays blocked until
publication completes.

A cross-page move records one command covering both pages. A repository test
checks that one Undo restores both pages before and after saving, and one Redo
reapplies the transfer. If a changed page is hidden, the existing confirmation
step still applies.

`ContinuousPagesDeviceTest` checks the pages reported throughout a lasso drag,
a delayed replacement, repeated publication of the same revision, undo during
preparation, a failed preparation and fresh pen input. The tests check page
availability using synthetic input. The user confirmed the flicker fix.
Large PDF annotation still needs physical review.

A selection can receive the first finger before the second arrives. The undo
detector now observes that initial contact and its motion while lasso retains
the single-finger interaction. A second eligible finger cancels the tentative
selection gesture. A drag, palm cancellation or third finger invalidates the tap
under the existing rules. The tablet regressions cover a double-tap over selected
ink and a double-tap on empty paper spanning the publication of a move.
Both cases failed before the correction and passed afterward. The separate
proof app’s `ViewportUiTest` also verifies that the first two-finger double-tap
over selected ink advances the durable revision once, makes Redo available
and preserves the zoomed viewport.

## Verification

The initial regression suite reproduced the problem with the exact pre-fix
adapter on TCL and API 33: three moves triggered three preparation requests in
each of Single page and Scroll pages modes. Both cases failed their zero-reload
assertion; rejection protection passed. The baseline was compiled from temporary
source copies, without replacing or reverting the working tree.

The final fixtures cover repeated pen and eligible-finger moves, multiple visible
pages, mixed native pen/highlighter/image/text selections, PDF-background reuse,
old-source republication and rejection cleanup. They assert no whole-page
preparation or canvas hiding after a same-page move, and exact source properties
apart from the requested coordinates. Worker tests compare transformed geometry
with canonical preparation and check recolor/insertion source identity. Existing
native geometry, text editing and stroke-resolution suites are also exercised.
A simulated native allocation failure verifies that failure is reported and the
next edit still succeeds without exhausting device memory.

See [executed commands and results](../testing/evidence/2026-11-06-imported-lasso-loading.json).
These tests do not establish human physical-pen comfort, Android Studio sync, or
clear the separately documented phone landscape-canvas limitation. Initial loads
and navigation to genuinely unprepared pages can still require preparation;
cross-page transfer behavior and document commands are unchanged.

## Try the review build

Use **NoteTaking lasso fix review**, a fresh application package
`com.andyvale.notetaking.lassoproof.review` with its own private library. Import a copy
through **Import file**, select strokes with Lasso, move/release repeatedly, and
repeat in Single page and Scroll pages modes. Required PDF dependencies still
need explicit selection through the existing import flow.

Existing applications and their private notes are not updated by this review
build. After user approval, the original TCL application was updated in place on
2026-11-06. A fresh private backup was independently recaptured and verified
before installation. All 146 original files matched immediately after installation;
after launch, only Android's `files/profileInstalled` installation cache changed.
Original library identities and note, asset, preference and draft checks matched.
See [deployment evidence](../testing/evidence/2026-11-06-original-app-update.json).

The synthetic smoke check reached a saved new stroke and lasso selection. After
an interruption, automation incorrectly reused the previous canvas coordinates
without checking the current note. The tablet was displaying another note in Pen
mode, so a short diagonal test gesture may have added ink there. Device input was
stopped and the user was informed; no automatic Undo or cleanup was attempted.
That interrupted smoke check was incomplete. The user subsequently opened a
document explicitly available for testing. With a fresh title check before each
action, three lasso moves, Undo/Redo and library return/reopening passed, advancing
saved revision 429 to 434. The reopened appearance was visually inspected. None
of the captured post-move layouts showed page preparation; these samples do not
prove the absence of every transient frame. Earlier isolated regression results
and the user's review-build acceptance remain separate evidence.

The fix overlaps the currently unstaged import integration, so its source changes
remain unstaged and a fix-only review patch is prepared against the captured
pre-fix working tree. Intended Conventional Commit:
`fix(editor): retain prepared imported lasso edits through publication`.

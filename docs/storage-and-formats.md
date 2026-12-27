# Storage, recovery, and portable projects

See [current implementation and review gates](implementation-status.md).
Dated entries below describe their own milestones. Later implementations
supersede their forecasts and stored record versions.

The private store writes snapshot 15, page 11 and draft 8 with managed assets.
These versions support closed Magic arrowheads. Older records default to open
heads. Both use the same explicit wing anchors and optional cubic shaft.
New saves require the updated reader, even for notes without arrows.
The broader recovery, asset, migration, and portable-format rules below remain
the implementation contract. Read the architecture in [AGENTS.md](../AGENTS.md).
Use the local
[permissions security](../.agents/skills/security/android-permissions-security/SKILL.md),
[intent security](../.agents/skills/security/android-intent-security/SKILL.md), and
[testing](../.agents/skills/testing/testing-setup/SKILL.md) skills for related work.

## Ownership and source of truth

Use persistent internal app storage for the working library. Do not put the only
copy of a document in a cache directory. External files are import sources or
export destinations, not live dependencies of an open note.

The library owns the logical course/folder hierarchy and document identities.
The document store owns versioned document contents and asset references. An
implementation may use Room for library metadata, but must define how that metadata
and the document store commit consistently. Search indexes, thumbnails, and render
caches are derived and rebuildable; they are never the only copy of note content.

Use generated internal identities and safe internal names. Keep user-visible names
as metadata. Renaming a course or note must not rewrite unrelated asset identities.
Reimport creates a separate document by default; replacing an existing document
must be explicit. Export/import is not automatic synchronization or conflict merge.

## Managed assets

Import copies PDF backgrounds and images into managed storage before publishing a
document that refers to them. Preserve original bytes where appropriate, rather
than repeatedly recompressing originals or retaining only previews. Asset types
must allow future audio attachments without requiring audio features now.

Prefer immutable asset revisions. Replacing a background creates a new asset
revision and validates page associations; it never silently mutates every note
that shares an asset. Deletion must account for references from current documents,
retained recovery revisions, and active export snapshots before reclaiming bytes.

Opening a missing-background `.xopp` must identify the missing dependency and allow
explicit relinking to a user-selected file. Never search arbitrary device paths or
fetch referenced URLs automatically. After relinking, store a private managed copy.

## Local document representation

The canonical private representation is application-owned and versioned. It must
retain editable geometry, page/layer order, backgrounds, asset identity, supported
imported properties, and source input useful for later recognition. See
[Ink](ink.md) and [recognition](recognition-and-search.md).

The exact encoding is an implementation gate. It must support migration and
bounded recovery; do not store raw Java object graphs, Android `Parcel` data, or
only vendor rendering meshes. `.xopp` export is a separate codec boundary so that
the app does not recompress a complete journal for every pen movement.

### Initial private snapshot format — 21 October 2026

Historical behavior; superseded by [schema 5](large-note-storage.md).

The first implementation stores version-1 JSON envelopes below
`filesDir/note-library-v1/<document-id>/revisions/`. It validates safe generated
identities, limits a snapshot to 16 MiB, writes and syncs a temporary file,
publishes it with an atomic move where supported, syncs the directory, reads the
published snapshot back, and retains the newest three valid revision files.
Damaged newest snapshots can fall back to an older valid revision; a damaged file
at the same revision is quarantined before replacement. A newer unsupported schema
blocks loading instead of being treated as corruption and overwritten.

This is a milestone format, not the final persistence-gate resolution. Each
completed edit currently queues an immutable full-document snapshot through one
conflated application-scope writer. New edits stop after a save failure or when
the visible/durable revision gap reaches 32, and the UI only reports saved after
the verified write returns. Append recovery records, asset transactions, true
migration fixtures, process-kill stages, disk-full injection, and reference-device
latency/backlog measurements are still required.

### Partial erasing and snapshot compatibility — 23 October 2026

Regular erasing stores retained stroke pieces as ordinary ink elements with new
identities, in their original layer and stacking position. One gesture is one
revision and one undo entry, using the existing durable snapshot writer. Cut
boundary samples add the optional `isInterpolated` field (default false for older
records). Version-1 readers configured to ignore unknown fields can still render
the geometry, but older app versions can lose interpolation provenance if they
rewrite it. Downgrading after partial erasing is therefore not a supported way to
preserve source metadata. No destructive migration of existing snapshots occurs.

### Initial library hierarchy metadata — 21 October 2026

Editor color choices live separately in the private `editor-colors-v1.json`
record, not in hierarchy metadata or document snapshots. It stores opaque ARGB
selection, ordered pinned favorites, and up to four recent unpinned colors.
AtomicFile writes run in the injected application IO scope and outlive editor
navigation. Input size and record structure are validated when loading. Missing
records use the common palette; corrupt/failed loads and failed writes surface
a retryable preference error. No document schema change is made for palette
preferences; each completed stroke already persists its actual brush color.
The record accepts older eight-recent profiles and presents their first four.
At most 12 new favorites can be pinned without displacing existing ones.

### Paper geometry and new-page presets — 23 October 2026

Schema 4 introduced PDF backgrounds; current writes use schema 5 and retain
readers for schemas 1–4. Older builds cannot read schema 5. The
optional document `newPagePreset` stores physical width/height in points and the
paper background. Its absence means inherit the current page when adding a page.
Existing snapshots load without destructive migration and are rewritten only as
normal new revisions. Current/all-page formatting and future presets are atomic
commands with one undo entry; resizing retains every layer and ink sample.
Readers supporting only schemas 1–2 refuse schema-3 snapshots, so downgrading is
not supported for newly saved notes. The existing unsupported-version guard must
prevent fallback/overwrite, and prior revision retention is not a downgrade path.

Folder identities, parent relationships, and note placements are stored separately
from document snapshots under
`filesDir/note-library-v1/.library-index/revisions/`. The version-1 index uses the
same staged, synced, verified revision-file approach and retains three revisions.
Existing notes without an index placement are recovered into the library root.
Folder and note display names remain metadata and never become private filesystem
paths; duplicate names are allowed.

Creating a note records its destination before publishing the document snapshot.
Moving a note changes only the library index. Folder renames and subtree moves
also change only that index: moving a folder changes its parent, preserving all
descendant folder identities and note placements. Destinations inside the source
subtree are rejected before writing, and a failed index write leaves the old
hierarchy visible. Renaming a note creates an ordinary
document revision so an open session, handwriting, and title cannot overwrite one
another. Deleting a non-empty folder requires explicit confirmation, covers every
descendant folder and note, and writes durable document tombstones before closing
sessions and staging private directories for deletion. Interrupted cleanup is
retried on a later library refresh without making deleted notes visible again.

Bulk selection deletion follows the same tombstone protocol in one index update
for the entire selected set, rather than invoking separate per-item deletions.
The repository accepts typed note/folder identities in one parent directory,
expands folder descendants once, and returns an exact confirmation summary.
Confirmation revalidates membership and affected identities; changed contents
require another confirmation. An index-write failure leaves every item visible;
cleanup failure after acceptance is reported explicitly and cannot resurrect
removed notes on refresh. This reuses the current index/snapshot schemas.

## Autosave and recovery

Each document has an ordered writer and monotonically advancing revision identity.
A completed editing command is applied exactly once to the session. The persistence
layer records enough information to recover that revision and periodically writes
a consolidated snapshot.

Required behavior:

- Drawing remains responsive while a completed edit waits for persistence. Track
  the difference between visible, pending, and durable revisions.
- Enqueue completed edits immediately. Do not depend only on an idle timer,
  navigation callback, `onStop`, or a scheduled background job for saving.
- Bound the pending queue and recovery log. If saving falls behind or fails, show
  the pending/failure state and prevent unbounded memory growth. Do not keep
  accepting unlimited edits while implying they are safe.
- A saved indicator refers to the durable revision, not a callback that merely
  accepted work. Specify and measure the maximum pending-edit window on the
  reference tablet before declaring autosave ready.
- Write snapshots through a staged, verified replacement that retains the previous
  valid snapshot until the new one is durable. A multi-file document needs a commit
  protocol for asset references and metadata; renaming one file is not a transaction
  over the whole library.
- Recovery handles truncated final records, interrupted snapshot replacement, and
  repeated startup. Replaying recovery must neither duplicate nor reorder edits.
- Store durable revision/command identities so a crash after writing but before UI
  acknowledgement cannot apply a command twice.
- Disk-full, I/O, corruption, and permission failures produce actionable outcomes.
  Do not reset the document to empty or overwrite a recoverable copy on load failure.

Undo/redo operates on document commands, not renderer state. Session undo is an
initial requirement; persisting the entire undo stack across launches is not.
Durable document recovery must work independently of whether undo history survives.

Before changing an encoding, migrate a copy and validate it. Document what an older
application can read. Never treat a Git revert as a data migration strategy.

## Xournal++ compatibility

Baseline: [Xournal++ 1.3.8](https://github.com/xournalpp/xournalpp/releases/tag/v1.3.8).
Maintain a matrix for each feature: readable, rendered accurately, editable,
preserved on export, and tested on desktop. These are distinct claims.

The first target set is pen/highlighter strokes, supported width/color/opacity
properties, ordered layers, page sizes/paper backgrounds, PDF backgrounds, and
images. Variable-width strokes and highlighter overlap must be checked visually
and structurally. Preserve original supported data for untouched elements; do not
normalize every imported object through a different brush algorithm on save.

Unknown objects/attributes need explicit handling. Opaque preservation is permitted
only when references, ordering, and surrounding edits remain safe. Retaining an
XML fragment is not proof that arbitrary edits are safe. If fidelity cannot be
maintained, restrict editing or require an explicit conversion to a new copy with
a clear limitation report. Never silently flatten layers or drop unsupported data.

Inspect the baseline's actual parser/writer and desktop-generated fixtures when
implementing the codec. Keep the original import available for recovery. Disable
external XML entities/resource resolution and enforce parsing/decompression limits.

App-specific timing and recognition metadata must not be required by Xournal++.
Keep such information in app project metadata where needed; a standalone `.xopp`
round trip may lose it. Treat missing input history as unknown. Recognition can
be rebuilt from the remaining content with separately evaluated quality.

## Complete-project export and restore

An export captures a consistent revision of each selected document and a matching
library hierarchy snapshot. A later bulk-library snapshot need not be globally
simultaneous, but must record its selected revisions and remain internally coherent.
Every selected document must include all dependencies it needs, even if an asset
is stored elsewhere in the private library or used by an unselected note.

Build exports in private staging. Resolve duplicate/unsafe display names without
overwriting other notes, and generate references valid within the exported tree.
Use relative attachment conventions verified in Xournal++ rather than Android
content URIs, absolute private paths, or assumptions about desktop working folders.

Support a directory tree and a ZIP transport of that tree. Do not rename ZIP
archives to `.xopp`. Complete app exports may contain a versioned manifest for
hierarchy, app metadata, and integrity checks. Xournal++ must open supported
documents without understanding that manifest. Checksums detect damage; they do
not authenticate an untrusted archive's author.

Restore must also accept ordinary `.xopp`/PDF inputs without our manifest. Treat
every incoming project as untrusted, including our own prior exports. Stage and
validate imports before committing library changes. On failure or cancellation,
leave existing documents intact and clean up staged assets.

External document providers differ in streaming and rename behavior. Do not assume
an atomic filesystem rename at an export destination. Report completion only after
the required writes/close operations succeed; report partial failures and attempt
cleanup of incomplete outputs. Never silently overwrite an existing export.

Protected documents follow [the vault export policy](security.md#protected-export).
Exports are copies. Importing a changed desktop note must invalidate stale derived
metadata when content no longer matches the metadata's source revision/fingerprint.

## PDF behavior

Treat the background as a managed document asset and annotations as editable
document elements. Preserve imported physical page size, rotation, CropBox/media
box relationships, and the transforms used to place handwriting.

PDF rendering and PDF export are separate capabilities. A bitmap renderer alone
does not establish a fidelity-preserving export path. Evaluate a backend on:

- Sharp output at print scale, original text/vector retention where supported,
  correct annotations, page order, transparency, clipping, and physical dimensions.
- Existing links, annotations, forms, and password-protected documents. Record
  actual support and clearly reject or describe unsupported cases.
- Bounded memory for large files, seekable input requirements, cancellation, and
  process isolation for untrusted input.
- Supported Android versions, maintenance, and licensing.

Initial PDF export is a viewing/printing output. Editable standard PDF annotations
in third-party editors are not yet promised. Do not overwrite the background PDF
with the annotated export, which could double-apply annotations on reopening.
Bulk separate/combined PDF output is deferred but must reuse the same export boundary.

## Acceptance and sources

Move an exported course to a new location, remove access to its original assets,
and open/edit it in the baseline desktop app. Restore it into a fresh app library.
Exercise interruptions and hostile inputs as specified in [testing.md](testing.md).

- [Xournal++ PDF attachments and export](https://xournalpp.github.io/guide/pdfs/)
- [Android private storage](https://developer.android.com/training/data-storage/app-specific)
- [Storage Access Framework](https://developer.android.com/training/data-storage/shared/documents-files)
- [Android PDF renderer](https://developer.android.com/reference/android/graphics/pdf/PdfRenderer)

## Whole-stroke selection edits — 24 October 2026

`EditStrokes` atomically replaces or deletes selected ink across ordered layers.
It carries expected original strokes, rejecting the entire edit if any source
has changed or disappeared. Replacements retain source identities, capture order,
and stacking positions. Empty layers remain. A completed move or deletion creates
one revision and one session Undo entry; selection creates none.

Movement bakes translation into ordinary document-point sample coordinates.
Brush dimensions, timing, pressure, tilt, orientation, interpolation flags, and
capture order remain unchanged. Off-page coordinates are retained and reopen
without clamping. Replacement meshes, selection boxes, IDs selected by the UI,
and worker indexes are derived/session state and are not serialized. Existing
schema 3 remains unchanged; no storage migration or new dependency is needed.

File-store tests reopen moved off-page strokes with input metadata intact;
repository tests cover durable move/delete and separate Undo entries plus stale
source rejection. Clipboard insertion/recoloring is implemented in milestone 2 below. Baked
scale/rotation/mirroring is implemented in milestone 3 below.

### Clipboard insertion and recoloring — milestone 2

`EditStrokes` now also appends ordered insertion lists into existing layers.
Expected originals are validated for duplication, even though they are retained.
Replacements require validated expected sources; insertion identities must be
new across the document and capture order must be fresh within the page. Invalid
sources, layers, identities, capture order, or stroke data reject the entire edit.
Duplicate/Paste each create one revision/Undo entry, as do Cut and recoloring.
Copy creates none. Empty destination layers are reused rather than adding layers.

Copies and recolored ink remain ordinary versioned stroke records. Relative
ordering, timing, pressure, tilt, orientation, interpolation flags, brush size, and
epsilon are retained; Paste/Duplicate bake only translation plus fresh identities
and capture order. Recolor changes only brush color. Off-page samples remain
stored. No schema migration, mesh serialization, dependency upgrade, or clipboard
persistence was introduced. Clipboard contents last only for the current process
and do not get restored by document Undo or reopening.

### Baked transformations — milestone 3

Scale, rotation, and horizontal/vertical reflection replace ordinary strokes via
one stale-source-validated `EditStrokes` command. Sample positions are transformed
in document points about the chosen anchor: the opposite frame corner/side for
resizing, or the rendered group's center for rotation/mirror buttons. Uniform
corner scaling multiplies
both brush size and epsilon, preserving relative rendering precision. Side resizing transforms
only sample paths with independent signed axis factors, preserving brush size and
epsilon. Crossing the opposite anchor produces a reflection on the affected axes.
Reflection and rotation keep brush dimensions unchanged. All input timing, pressure, tilt,
orientation and interpolation flags are preserved, as are identities, capture
order and existing layer/stack positions. Off-page coordinates remain valid.

No matrix, selection frame, handle state or SDK mesh is persisted. Schema 3 and
the pinned Ink dependency remain unchanged. File-store regression tests reopen
combined scaled/rotated/reflected records with their metadata and brush dimensions.
One completed transformation creates one revision/Undo entry; cancellation and
rejection leave the document unchanged. Undo restores original stored geometry.

Resize frames, fixed anchors, pending preview meshes, and side-request queues are
session/derived data. Even non-uniform side edits bake into ordinary sample
coordinates; the user chose unchanged pen thickness for sides. Schema 3 remains
unchanged. Tests reopen stretched/reflected paths with the original brush.

## Managed PDF notes — 24 October 2026

Schema 4 adds `PageBackground.Pdf`: immutable asset identity, SHA-256, original
page index, double-precision MediaBox/CropBox, rotation, UserUnit, exact physical
size and PDF-to-document transform. Ink retains its existing physical Float
coordinates; the original geometry/bytes remain exact for export. Asset records
contain no source URI or external path. Readers for schemas 1–3 remain available;
notes upgrade on their next successful write, with previous snapshots retained
until verification. Older applications cannot read newly written schema 4.

`AssetStore` owns private original-byte copies under `files/pdf-assets`; writes
are bounded, hashed, synced, atomically renamed and verified. Import stages the
note separately, verifies assets and snapshots, and publishes placement plus the
note under the repository lock. A failed publication is tombstoned and cleaned up.
Missing/damaged assets produce an explicit background error, never a blank page.
Page deletion/Undo retains the original asset; deleting the note removes its assets.
Open export descriptors pin bytes through concurrent note deletion. Startup recovery discards unpublished staging, unreferenced owner assets and
interrupted private temporary outputs; active imports and corrupt-note warnings
prevent unsafe asset reclamation.

`PdfTransfer` interprets user-selected content URIs behind the Android adapter.
Import always copies the original, so removing access to the source is harmless.
PDF pages have fixed backgrounds/dimensions. Add uses the future paper preset,
otherwise blank A4. Current-page settings are disabled on PDFs; All paper pages
and future pages changes only paper pages plus the preset, in one Undo command.

Export awaits a durable revision and atomically pins assets, preserves page order,
and builds/validates a private temporary PDF. It copies original PDF content,
fonts, text and vectors; pressure-aware Ink mesh outlines and ordinary paper
patterns become vector paths. Viewing/printing bakes visible original static
annotation appearances into page content before appending ordinary vector ink.
With annotations preserves original annotation objects and adds one printable
vector handwriting Stamp per PDF/paper page. Some viewers omit annotation layers;
the UI offers both policies explicitly. The private original stays unchanged. Repeated
export starts from original bytes, preventing double-applied handwriting.

Only after validation does export open the selected destination. Success follows
stream flush/close. Only private PDF staging files are deleted on failure or
cancellation. A supplied destination stays under caller ownership and may
contain an empty or partial file. Check it before use.
The current integration accepts one original PDF source per note plus paper pages;
appending a PDF is deferred. No system clipboard is used for strokes; explicit
PDF text Copy alone writes to Android's clipboard.

See [PDF evidence and bounded subset](pdf-backend.md). Editable `.xopp` import
**and export** remain deferred requirements and are not replaced by PDF output.

## Large-note storage milestone — 25 October 2026

[Schema 5 and measured opening behavior](large-note-storage.md) supersedes the
earlier whole-note JSON limit and failed-save editing policy. Page records preserve
source samples and ordered layers; Xournal++ exchange followed in separate milestones.

### Intersection-gap regression is derived rendering — 25 October 2026

The reported white gaps on reopened handwriting were reproduced without storage:
an even-odd outline fill differed from SDK non-zero winding. The compact-record
integration proof saves/reopens the fixture, checks complete source equality and
mapped samples, and verifies filled intersections. The correction changes neither
schema 5 nor source assets/records; existing notes need no destructive repair.
See [rendering details](ink.md).

## Adaptive derived resources — 25 October 2026

[Page preloading](page-preloading.md) changes volatile editor resources only.
Cached meshes/outlines, PDF bitmaps/text and display lists are never document
truth. Eviction, pressure and cancellation do not remove pages, source samples,
managed assets or durable revisions. Cache matches use immutable source identity
and background/geometry; edits and Undo invalidate stale resources. There is no
schema migration, dependency change or persistent render-cache format.

## Undo/Redo durability — 25 October 2026

History remains memory-only with a combined 100-entry Undo/Redo bound. Before/after
snapshots share immutable page/sample data. Each applied Undo or Redo publishes a
new revision through the same ordered save path; Saved still means durable storage,
not merely a successful history request. Failed/rejected requests do not move the
cursor. After a save failure or excessive pending revisions, only reductions in
content are accepted, including for Redo; retry can make a blocked restore usable.

New edits clear Redo. History scope/cursor tokens and UI confirmations are not
stored in schema 5, exported, or restored after process termination. Session reuse
while the process lives can retain history across note navigation. No migration,
managed-asset cleanup or original-ink conversion is introduced.

## Pinned-color preference upgrade — 25 October 2026

The private `editor-colors-v1.json` filename is retained, but its record version
is now 2. Readers accept versions 1 and 2; new writes use 2. Missing/legacy empty
pins seed the four initial favorites once. Nonempty legacy pins retain their
order, including profiles above the current cap; pinning remains disabled at or
above 12 while unpinning stays available. Version-2 empty lists are intentional
and never reseeded. The existing AtomicFile writer persists upgrades and exposes
write failures through preference retry feedback.

This changes app preferences only, not note schema 5 or document revisions. Older
builds that only accept preference version 1 cannot read the upgraded palette and
will report a preference-load failure; reverting app code does not downgrade that
record. Source ink, note dimensions, PDF assets and export formats are unchanged.

## Pen-button preferences — 25 October 2026

`pen-shortcuts-v1.json` is a new, separate app-private AtomicFile record, version 1.
It stores Android device descriptors and user-confirmed channel mappings, actions,
Hold/Toggle, Pen-only/All-tools and lasso settings. It reads bounded data and reports
load/write failures with retry; opening a missing/corrupt record never assigns or
overwrites buttons automatically. Runtime numeric IDs, pressed states, positions
and editor-session toggle latches are not stored. Note schema 5, color record
version 2, PDF assets and exchange formats are unchanged. See [pen buttons](pen-buttons.md).

## Typed text: schema 6 and page record 2

Schema 6 adds uniform text elements with stable identity, UTF-8 body, font/style, physical bounds and layout version. Page-record 2 reads the existing ink tag and the new text tag; version-1 records remain readable. Schemas 1–5 remain supported, explicitly including schema-5 compact manifests. Previous verified revisions and unchanged page reuse remain. Older builds refuse schema 6. Recoverable text drafts use a separate private bounded AtomicFile record; they are not durable document edits. See [draft semantics and limits](typed-text.md) and [security](typed-text-security.md).

## Single-note XOPP export records — milestone 3 review

[Editable XOPP export](xopp-export.md) adds snapshot schema 13, page record 9 and
text-draft record 7, retaining earlier readers and recovery revisions. Native
filled rectangles retain physical bounds, fill opacity and outline width. The
manifest owns companion-source references and persistent import notices. A tested
version-12 manifest/version-8 page migration retains the previous valid record.
Older builds cannot read new records; code rollback is not a data downgrade.

A complete directory contains native XOPP, required PDF bytes and a version-2
companion with arrowhead style. Version-1 companions remain readable. Normalized exact page fingerprints guard restoration of original pen
samples, Magic geometry and text formatting. Any changed/ambiguous page retains
its native content with a notice instead of stale application semantics. See the
export document for the conservative matching boundary and standalone omissions.

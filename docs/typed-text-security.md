# Typed-text security boundary

All layout, draft saving and PDF generation run on-device. Typed text is plain
text, never interpreted as HTML, script, TeX, a path or an external resource.
The bundled unmodified DejaVu 2.37 programs have SHA-256 and cmap manifests plus
their license notice. Fonts are loaded from APK assets; accepted boxes cannot
silently use a system fallback. Glyph coverage errors retain the draft.

Drafts are private app-owned AtomicFile records, not Android clipboard entries or
exported documents. Names derive from validated stable document identities.
Reads are size-bounded, malformed drafts produce a recovery error, and the
conflating writer exposes failure/retry. Note contents must not be logged.
Document deletion removes its private draft durably and prevents queued/late
editor writes from recreating it. Tests remove only their synthetic note/draft.

Page records validate UTF-8 lengths, element counts, finite coordinates, known
font/style/layout tags and supported versions before allocation/publication.
Schema-5 compact manifests remain on the compact decoder. Unsupported future
versions fail clearly rather than opening as blank data.

PDF overlays are built privately from one durable revision; the isolated QPDF
worker receives a bounded byte stream, rejects unsafe active structures and
combines fonts/text/vector paths without network access. New text overlays have
a 60 MiB cap within a 64 MiB request cap. Partial/canceled exports do not claim
success. Android URI handling remains in the existing transfer adapter.

There is no formula interpreter or XOPP parser in this milestone. Future formula
rendering must separately prove resource limits, packaged-only resources, blocked
network/navigation/file access and non-execution of imported source. These are
implementation gates, not claims supplied by the typed-text foundation.

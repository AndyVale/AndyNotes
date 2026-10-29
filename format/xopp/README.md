# XOPP stream boundary

`XoppCodec.read` accepts ordinary gzip/XML Xournal++ 1.3.8 files and returns
external-format DTOs in physical points. It does not open paths, resolve assets,
decode images, execute formula source, publish documents or provide an exporter.
Dependency filenames are requests for the orchestration layer to satisfy through
explicitly granted inputs. Asset bytes remain untrusted after XML parsing.

The SAX reader refuses DTDs, entities, external resolution, namespaces, unknown
objects/properties, unsupported fonts/opacity and unsafe reference names. Limits
cover input bytes, decompression, depth, attributes, objects, samples, tokens,
embedded bytes and parsing time; the callback supplies caller cancellation.
Failures have fixed safe messages and never return a partial document.

Run `./gradlew :format:xopp:test` with the supported JDK. Tests include the
desktop-authored synthetic corpus under `testing/xopp`, malformed geometry,
resource caps, hostile XML, cancellation and gzip/ZIP distinction. These tests
establish the stream boundary only, not asset safety or Android appearance.

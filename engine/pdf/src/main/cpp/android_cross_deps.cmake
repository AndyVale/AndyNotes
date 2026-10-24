# QPDF invokes FindPkgConfig directly. Do not discover host macOS/Linux codecs
# while cross-compiling Android. Android zlib and pinned JPEG paths are explicit.
set(ENV{PKG_CONFIG_LIBDIR} "${CMAKE_BINARY_DIR}/empty-pkgconfig")
set(ENV{PKG_CONFIG_PATH} "")

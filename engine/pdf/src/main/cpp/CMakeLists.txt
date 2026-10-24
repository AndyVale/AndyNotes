cmake_minimum_required(VERSION 3.31.6)
project(note_pdf LANGUAGES C CXX)
set(CMAKE_CXX_STANDARD 20)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
include(ExternalProject)
set(CROSS_ARGS
    -DCMAKE_TOOLCHAIN_FILE=${CMAKE_TOOLCHAIN_FILE}
    -DCMAKE_MAKE_PROGRAM=${CMAKE_MAKE_PROGRAM}
    -DANDROID_ABI=${ANDROID_ABI} -DANDROID_PLATFORM=android-33
    -DANDROID_STL=c++_shared -DCMAKE_BUILD_TYPE=Release
    -DCMAKE_POSITION_INDEPENDENT_CODE=ON -DCMAKE_C_FLAGS=-fPIC)
ExternalProject_Add(jpeg_build
    SOURCE_DIR "${PDF_DEPS}/jpeg"
    BINARY_DIR "${CMAKE_CURRENT_BINARY_DIR}/jpeg"
    CMAKE_ARGS ${CROSS_ARGS} -DENABLE_SHARED=OFF -DENABLE_STATIC=ON
        -DWITH_TOOLS=OFF -DWITH_TURBOJPEG=OFF -DWITH_SIMD=OFF
    BUILD_COMMAND ${CMAKE_COMMAND} --build <BINARY_DIR> --target jpeg-static --parallel 4
    INSTALL_COMMAND ""
    BUILD_BYPRODUCTS "${CMAKE_CURRENT_BINARY_DIR}/jpeg/libjpeg.a")
ExternalProject_Add(qpdf_build
    DEPENDS jpeg_build
    SOURCE_DIR "${PDF_DEPS}/qpdf"
    BINARY_DIR "${CMAKE_CURRENT_BINARY_DIR}/qpdf"
    CMAKE_ARGS ${CROSS_ARGS} -DBUILD_SHARED_LIBS=OFF -DBUILD_STATIC_LIBS=ON
        -DBUILD_DOC=OFF -DINSTALL_EXAMPLES=OFF -DUSE_IMPLICIT_CRYPTO=OFF
        -DREQUIRE_CRYPTO_NATIVE=ON -DDEFAULT_CRYPTO=native
        -DCMAKE_PROJECT_TOP_LEVEL_INCLUDES=${CMAKE_CURRENT_SOURCE_DIR}/android_cross_deps.cmake
        -DZLIB_H_PATH=${CMAKE_SYSROOT}/usr/include
        -DLIBJPEG_H_PATH=${PDF_DEPS}/jpeg/src
        -DLIBJPEG_LIB_PATH=${CMAKE_CURRENT_BINARY_DIR}/jpeg/libjpeg.a
        "-DCMAKE_CXX_FLAGS=-fPIC -I${CMAKE_CURRENT_BINARY_DIR}/jpeg"
    BUILD_COMMAND ${CMAKE_COMMAND} --build <BINARY_DIR> --target libqpdf --parallel 4
    INSTALL_COMMAND ""
    BUILD_BYPRODUCTS "${CMAKE_CURRENT_BINARY_DIR}/qpdf/libqpdf/libqpdf.a")
add_library(pdfium SHARED IMPORTED)
set_target_properties(pdfium PROPERTIES IMPORTED_LOCATION "${PDF_DEPS}/pdfium/jni/${ANDROID_ABI}/libpdfium.so")
add_library(qpdf STATIC IMPORTED)
set_target_properties(qpdf PROPERTIES IMPORTED_LOCATION "${CMAKE_CURRENT_BINARY_DIR}/qpdf/libqpdf/libqpdf.a")
add_library(jpeg STATIC IMPORTED)
set_target_properties(jpeg PROPERTIES IMPORTED_LOCATION "${CMAKE_CURRENT_BINARY_DIR}/jpeg/libjpeg.a")
add_library(note_pdf SHARED pdf_bridge.cpp)
add_dependencies(note_pdf qpdf_build)
target_include_directories(note_pdf PRIVATE "../../../third_party/pdfium/include" "${PDF_DEPS}/qpdf/include")
target_link_libraries(note_pdf PRIVATE qpdf jpeg pdfium z jnigraphics log)
target_link_options(note_pdf PRIVATE "-Wl,-z,max-page-size=16384" "-Wl,-z,common-page-size=16384")

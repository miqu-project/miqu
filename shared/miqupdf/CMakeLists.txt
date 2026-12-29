cmake_minimum_required(VERSION 3.20)
project(miqupdf LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

if(ANDROID)
    if(CMAKE_ANDROID_ARCH_ABI STREQUAL "arm64-v8a")
        set(MIQUPDF_PDFIUM_PLATFORM "android-arm64")
    elseif(CMAKE_ANDROID_ARCH_ABI STREQUAL "armeabi-v7a")
        set(MIQUPDF_PDFIUM_PLATFORM "android-arm")
    elseif(CMAKE_ANDROID_ARCH_ABI STREQUAL "x86_64")
        set(MIQUPDF_PDFIUM_PLATFORM "android-x64")
    else()
        message(FATAL_ERROR "Unsupported Android ABI for miqupdf: ${CMAKE_ANDROID_ARCH_ABI}")
    endif()
else()
    set(MIQUPDF_PDFIUM_PLATFORM "linux-x64")
endif()

set(MIQUPDF_PDFIUM_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/third_party/pdfium/${MIQUPDF_PDFIUM_PLATFORM}")
if(NOT EXISTS "${MIQUPDF_PDFIUM_ROOT}/lib/libpdfium.so")
    message(FATAL_ERROR
        "Missing PDFium prebuilt for '${MIQUPDF_PDFIUM_PLATFORM}' at ${MIQUPDF_PDFIUM_ROOT}.\n"
        "Run: ${CMAKE_CURRENT_SOURCE_DIR}/fetch_pdfium.sh ${MIQUPDF_PDFIUM_PLATFORM}")
endif()

add_library(pdfium_prebuilt SHARED IMPORTED GLOBAL)
set_target_properties(pdfium_prebuilt PROPERTIES
    IMPORTED_LOCATION "${MIQUPDF_PDFIUM_ROOT}/lib/libpdfium.so"
    INTERFACE_INCLUDE_DIRECTORIES "${MIQUPDF_PDFIUM_ROOT}/include"
)

add_library(miqupdf STATIC
    src/miqupdf.cpp
)

target_include_directories(miqupdf
    PUBLIC
        "${CMAKE_CURRENT_SOURCE_DIR}/include"
    PRIVATE
        "${MIQUPDF_PDFIUM_ROOT}/include"
)

target_link_libraries(miqupdf PUBLIC pdfium_prebuilt)

target_compile_options(miqupdf PRIVATE
    -Wall -Wextra -Wpedantic
    -Wno-unused-parameter
)

set(MIQUPDF_PDFIUM_LIB_FILE "${MIQUPDF_PDFIUM_ROOT}/lib/libpdfium.so" CACHE INTERNAL "")
set(MIQUPDF_PDFIUM_LIB_DIR "${MIQUPDF_PDFIUM_ROOT}/lib" CACHE INTERNAL "")

if(NOT ANDROID)
    option(MIQUPDF_BUILD_SMOKE_TEST "Build miqupdf_smoke CLI tool" ON)
    if(MIQUPDF_BUILD_SMOKE_TEST)
        add_executable(miqupdf_smoke src/smoke_test.cpp)
        target_link_libraries(miqupdf_smoke PRIVATE miqupdf)
        set_target_properties(miqupdf_smoke PROPERTIES
            INSTALL_RPATH "${CMAKE_INSTALL_PREFIX}/lib;$ORIGIN/../lib"
            BUILD_RPATH "${MIQUPDF_PDFIUM_ROOT}/lib"
        )
    endif()

    include(GNUInstallDirs)
    install(FILES "${MIQUPDF_PDFIUM_ROOT}/lib/libpdfium.so"
            DESTINATION "${CMAKE_INSTALL_LIBDIR}")
endif()

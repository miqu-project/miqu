cmake_minimum_required(VERSION 3.22.1)
project(miqupdf_jni LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(MIQUPDF_BUILD_SMOKE_TEST OFF CACHE BOOL "" FORCE)
# path from mobile/reader/app/src/main/cpp -> miqu/shared/crossplatform/miqupdf
set(MIQUPDF_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../../../shared/crossplatform/miqupdf")
add_subdirectory("${MIQUPDF_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/miqupdf_build")

add_library(miqupdf_jni SHARED
    miqupdf_jni.cpp
)

target_link_libraries(miqupdf_jni PRIVATE
    miqupdf
    android
    jnigraphics
    log
)

target_compile_options(miqupdf_jni PRIVATE
    -Wall -Wextra
    -Wno-unused-parameter
)

# Ensure prebuilt libpdfium.so is packaged alongside libmiqupdf_jni.so in the APK.
add_custom_command(TARGET miqupdf_jni POST_BUILD
    COMMAND ${CMAKE_COMMAND} -E copy_if_different
        "${MIQUPDF_PDFIUM_LIB_FILE}"
        "$<TARGET_FILE_DIR:miqupdf_jni>/libpdfium.so"
    COMMENT "Packaging libpdfium.so for ${ANDROID_ABI}"
)

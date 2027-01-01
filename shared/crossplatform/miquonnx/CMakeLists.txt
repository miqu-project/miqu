cmake_minimum_required(VERSION 3.20)
project(miquonnx LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

# Canonical shared ONNX Runtime package for desktop Miqu apps (miquvoice, future recitation, etc.).
# Checks a standalone third_party layout first, then falls back to the pinned libonnxruntime.so
# shipped alongside sherpa-onnx so no large binary is duplicated or re-downloaded.
set(MIQUONNX_LIB_CANDIDATES
    "${CMAKE_CURRENT_SOURCE_DIR}/third_party/linux-x64/lib/libonnxruntime.so"
    "${CMAKE_CURRENT_SOURCE_DIR}/../miquvoice/third_party/sherpa-onnx/linux-x64/lib/libonnxruntime.so"
)

set(MIQUONNX_RUNTIME_LIB "")
foreach(_cand IN LISTS MIQUONNX_LIB_CANDIDATES)
    if(EXISTS "${_cand}")
        set(MIQUONNX_RUNTIME_LIB "${_cand}")
        break()
    endif()
endforeach()

if(MIQUONNX_RUNTIME_LIB STREQUAL "")
    message(FATAL_ERROR
        "Missing libonnxruntime.so for miquonnx.\n"
        "Run: ${CMAKE_CURRENT_SOURCE_DIR}/../miquvoice/fetch_sherpa.sh linux-x64")
endif()

include(GNUInstallDirs)

add_library(miquonnx SHARED IMPORTED GLOBAL)
set_target_properties(miquonnx PROPERTIES
    IMPORTED_LOCATION "${MIQUONNX_RUNTIME_LIB}"
)

set(MIQUONNX_INCLUDE_DIR "${CMAKE_CURRENT_SOURCE_DIR}/third_party/include")
if(EXISTS "${MIQUONNX_INCLUDE_DIR}/onnxruntime_c_api.h")
    set_target_properties(miquonnx PROPERTIES
        INTERFACE_INCLUDE_DIRECTORIES "${MIQUONNX_INCLUDE_DIR}"
    )
    install(DIRECTORY "${MIQUONNX_INCLUDE_DIR}/"
        DESTINATION "${CMAKE_INSTALL_INCLUDEDIR}/miquonnx"
    )
else()
    message(STATUS "miquonnx: C/C++ headers not fetched yet (run shared/crossplatform/miquonnx/fetch_onnxruntime.sh for direct ONNX consumers like recitation)")
endif()

get_filename_component(MIQUONNX_LIB_DIR "${MIQUONNX_RUNTIME_LIB}" DIRECTORY)
set(MIQUONNX_LIB_DIR "${MIQUONNX_LIB_DIR}" CACHE INTERNAL "Directory containing libonnxruntime.so")

install(FILES
    "${MIQUONNX_RUNTIME_LIB}"
    DESTINATION "${CMAKE_INSTALL_LIBDIR}"
)

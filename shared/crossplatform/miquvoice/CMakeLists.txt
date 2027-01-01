cmake_minimum_required(VERSION 3.20)
project(miquvoice LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

set(MIQUVOICE_SHERPA_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/third_party/sherpa-onnx")
set(MIQUVOICE_INCLUDE_DIR "${MIQUVOICE_SHERPA_ROOT}/include")
set(MIQUVOICE_LIB_DIR "${MIQUVOICE_SHERPA_ROOT}/linux-x64/lib")

if(NOT EXISTS "${MIQUVOICE_LIB_DIR}/libsherpa-onnx-c-api.so")
    message(FATAL_ERROR
        "Missing sherpa-onnx Linux libraries at ${MIQUVOICE_LIB_DIR}.\n"
        "Run: ${CMAKE_CURRENT_SOURCE_DIR}/fetch_sherpa.sh linux-x64")
endif()

add_library(sherpa_onnx_c_api SHARED IMPORTED GLOBAL)
set_target_properties(sherpa_onnx_c_api PROPERTIES
    IMPORTED_LOCATION "${MIQUVOICE_LIB_DIR}/libsherpa-onnx-c-api.so"
    INTERFACE_INCLUDE_DIRECTORIES "${MIQUVOICE_INCLUDE_DIR}"
)

add_library(miquvoice STATIC
    src/miquvoice.cpp
)

target_include_directories(miquvoice
    PUBLIC
        "${CMAKE_CURRENT_SOURCE_DIR}/include"
    PRIVATE
        "${MIQUVOICE_INCLUDE_DIR}"
)

if(TARGET miquonnx)
    target_link_libraries(miquvoice PUBLIC sherpa_onnx_c_api miquonnx)
else()
    target_link_libraries(miquvoice PUBLIC sherpa_onnx_c_api)
endif()
target_compile_options(miquvoice PRIVATE -Wall -Wextra -Wpedantic -Wno-unused-parameter)

option(MIQUVOICE_BUILD_SMOKE_TEST "Build miquvoice_smoke CLI tool" ON)
if(MIQUVOICE_BUILD_SMOKE_TEST)
    add_executable(miquvoice_smoke src/smoke_test.cpp)
    target_link_libraries(miquvoice_smoke PRIVATE miquvoice)
    set_target_properties(miquvoice_smoke PROPERTIES
        INSTALL_RPATH "${CMAKE_INSTALL_PREFIX}/lib;$ORIGIN/../lib"
        BUILD_RPATH "${MIQUVOICE_LIB_DIR}"
    )
endif()

include(GNUInstallDirs)
if(TARGET miquonnx)
    install(FILES
        "${MIQUVOICE_LIB_DIR}/libsherpa-onnx-c-api.so"
        DESTINATION "${CMAKE_INSTALL_LIBDIR}"
    )
else()
    install(FILES
        "${MIQUVOICE_LIB_DIR}/libsherpa-onnx-c-api.so"
        "${MIQUVOICE_LIB_DIR}/libonnxruntime.so"
        DESTINATION "${CMAKE_INSTALL_LIBDIR}"
    )
endif()
install(PROGRAMS fetch_models.sh DESTINATION "${CMAKE_INSTALL_BINDIR}" RENAME miquvoice-fetch-models)

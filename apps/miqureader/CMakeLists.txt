cmake_minimum_required(VERSION 3.20)
project(miqureader LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_EXPORT_COMPILE_COMMANDS ON)

set(CMAKE_INSTALL_RPATH "${CMAKE_INSTALL_PREFIX}/lib;$ORIGIN/../lib")
set(CMAKE_BUILD_WITH_INSTALL_RPATH TRUE)

find_package(PkgConfig REQUIRED)
find_package(Threads REQUIRED)
pkg_check_modules(PULSE_SIMPLE REQUIRED IMPORTED_TARGET libpulse-simple)

if(NOT TARGET PkgConfig::MIQUTOOLKIT)
    pkg_check_modules(MIQUTOOLKIT REQUIRED IMPORTED_TARGET miqutoolkit)
endif()

add_executable(miqureader
    src/main.cpp
    src/pdf_canvas_view.cpp
    src/reader_app.cpp
)

target_include_directories(miqureader PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/src
)

# When built standalone (outside the root monorepo CMakeLists.txt),
# pull in miquonnx first so miquvoice links the canonical shared runtime,
# then miqupdf and miquvoice without their standalone smoke-test binaries.
set(_MIQU_SHARED_CROSS_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../shared/crossplatform")
if(NOT TARGET miquonnx AND EXISTS "${_MIQU_SHARED_CROSS_DIR}/miquonnx/CMakeLists.txt")
    add_subdirectory("${_MIQU_SHARED_CROSS_DIR}/miquonnx" "${CMAKE_CURRENT_BINARY_DIR}/shared_crossplatform/miquonnx")
endif()
if(NOT TARGET miqupdf AND EXISTS "${_MIQU_SHARED_CROSS_DIR}/miqupdf/CMakeLists.txt")
    set(MIQUPDF_BUILD_SMOKE_TEST OFF CACHE BOOL "" FORCE)
    add_subdirectory("${_MIQU_SHARED_CROSS_DIR}/miqupdf" "${CMAKE_CURRENT_BINARY_DIR}/shared_crossplatform/miqupdf")
endif()
if(NOT TARGET miquvoice AND EXISTS "${_MIQU_SHARED_CROSS_DIR}/miquvoice/CMakeLists.txt")
    set(MIQUVOICE_BUILD_SMOKE_TEST OFF CACHE BOOL "" FORCE)
    add_subdirectory("${_MIQU_SHARED_CROSS_DIR}/miquvoice" "${CMAKE_CURRENT_BINARY_DIR}/shared_crossplatform/miquvoice")
endif()

target_link_libraries(miqureader PRIVATE
    PkgConfig::MIQUTOOLKIT
    miqupdf
    miquvoice
    PkgConfig::PULSE_SIMPLE
    Threads::Threads
    stdc++fs
)

# Local in-tree dev tree fallback (standalone builds outside monorepo)
if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/build/libmiqutoolkit.so")
    target_link_libraries(miqureader PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/build/libmiqutoolkit.so")
elseif(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../miqutoolkit/build/libmiqutoolkit.so")
    target_link_libraries(miqureader PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../miqutoolkit/build/libmiqutoolkit.so")
endif()

if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/include")
    target_include_directories(miqureader BEFORE PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/include")
elseif(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../miqutoolkit/include")
    target_include_directories(miqureader BEFORE PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../miqutoolkit/include")
endif()

target_compile_options(miqureader PRIVATE
    -Wall -Wextra -Wpedantic
    -Wno-unused-parameter
)

include(GNUInstallDirs)
install(TARGETS miqureader RUNTIME DESTINATION ${CMAKE_INSTALL_BINDIR})
install(FILES assets/miqureader.conf DESTINATION ${CMAKE_INSTALL_DATADIR}/miqureader)
install(FILES assets/miqureader.desktop DESTINATION ${CMAKE_INSTALL_DATADIR}/applications)

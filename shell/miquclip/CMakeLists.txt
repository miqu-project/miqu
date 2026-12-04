cmake_minimum_required(VERSION 3.20)
project(miquclip LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_EXPORT_COMPILE_COMMANDS ON)

set(CMAKE_INSTALL_RPATH "${CMAKE_INSTALL_PREFIX}/lib;$ORIGIN/../lib")
set(CMAKE_BUILD_WITH_INSTALL_RPATH TRUE)

find_package(PkgConfig REQUIRED)
pkg_check_modules(WAYLAND_CLIENT REQUIRED IMPORTED_TARGET wayland-client)
pkg_check_modules(WAYLAND_PROTOCOLS REQUIRED wayland-protocols>=1.39)
pkg_check_modules(XKBCOMMON REQUIRED IMPORTED_TARGET xkbcommon)
find_program(WAYLAND_SCANNER wayland-scanner REQUIRED)
pkg_get_variable(WAYLAND_PROTOCOLS_DIR wayland-protocols pkgdatadir)

if(NOT TARGET PkgConfig::MIQUTOOLKIT)
    pkg_check_modules(MIQUTOOLKIT REQUIRED IMPORTED_TARGET miqutoolkit)
endif()

set(DATA_CONTROL_XML "${WAYLAND_PROTOCOLS_DIR}/staging/ext-data-control/ext-data-control-v1.xml")
add_custom_command(
    OUTPUT ${CMAKE_CURRENT_BINARY_DIR}/ext-data-control-v1-client-protocol.h
    COMMAND ${WAYLAND_SCANNER} client-header ${DATA_CONTROL_XML} ${CMAKE_CURRENT_BINARY_DIR}/ext-data-control-v1-client-protocol.h
    DEPENDS ${DATA_CONTROL_XML}
)
add_custom_command(
    OUTPUT ${CMAKE_CURRENT_BINARY_DIR}/ext-data-control-v1-client-protocol.c
    COMMAND ${WAYLAND_SCANNER} private-code ${DATA_CONTROL_XML} ${CMAKE_CURRENT_BINARY_DIR}/ext-data-control-v1-client-protocol.c
    DEPENDS ${DATA_CONTROL_XML}
)

add_executable(miquclip
    src/main.cpp
    src/core/clip_store.cpp
    src/wayland/data_control.cpp
    src/ui/picker_window.cpp
    ${CMAKE_CURRENT_BINARY_DIR}/ext-data-control-v1-client-protocol.c
    ${CMAKE_CURRENT_BINARY_DIR}/ext-data-control-v1-client-protocol.h
)

target_include_directories(miquclip PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/src
    ${CMAKE_CURRENT_BINARY_DIR}
)

if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/include")
    target_include_directories(miquclip BEFORE PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/include")
endif()

target_link_libraries(miquclip PRIVATE
    PkgConfig::MIQUTOOLKIT
    PkgConfig::WAYLAND_CLIENT
    PkgConfig::XKBCOMMON
    stdc++fs
)

if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/build/libmiqutoolkit.so")
    target_link_libraries(miquclip PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/build/libmiqutoolkit.so")
endif()

target_compile_options(miquclip PRIVATE
    -Wall -Wextra -Wpedantic
    -Wno-unused-parameter
)

include(GNUInstallDirs)
install(TARGETS miquclip RUNTIME DESTINATION ${CMAKE_INSTALL_BINDIR})
install(FILES assets/miquclip.conf DESTINATION ${CMAKE_INSTALL_DATADIR}/miquclip)

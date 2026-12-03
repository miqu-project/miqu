cmake_minimum_required(VERSION 3.20)
project(miqushot LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_EXPORT_COMPILE_COMMANDS ON)

set(CMAKE_INSTALL_RPATH "${CMAKE_INSTALL_PREFIX}/lib;$ORIGIN/../lib")
set(CMAKE_BUILD_WITH_INSTALL_RPATH TRUE)

find_package(PkgConfig REQUIRED)
pkg_check_modules(WAYLAND_CLIENT REQUIRED IMPORTED_TARGET wayland-client)
pkg_check_modules(CAIRO REQUIRED IMPORTED_TARGET cairo)
pkg_check_modules(PANGOCAIRO REQUIRED IMPORTED_TARGET pangocairo)
pkg_check_modules(GDK_PIXBUF REQUIRED IMPORTED_TARGET gdk-pixbuf-2.0)
pkg_check_modules(XKBCOMMON REQUIRED IMPORTED_TARGET xkbcommon)
find_program(WAYLAND_SCANNER wayland-scanner REQUIRED)

if(NOT TARGET PkgConfig::MIQUTOOLKIT)
    pkg_check_modules(MIQUTOOLKIT REQUIRED IMPORTED_TARGET miqutoolkit)
endif()

# Generate wlr-screencopy-unstable-v1 client protocol
set(SCREENCOPY_XML "${CMAKE_CURRENT_SOURCE_DIR}/protocols/wlr-screencopy-unstable-v1.xml")
add_custom_command(
    OUTPUT ${CMAKE_CURRENT_BINARY_DIR}/wlr-screencopy-unstable-v1-client-protocol.h
    COMMAND ${WAYLAND_SCANNER} client-header ${SCREENCOPY_XML} ${CMAKE_CURRENT_BINARY_DIR}/wlr-screencopy-unstable-v1-client-protocol.h
    DEPENDS ${SCREENCOPY_XML}
)
add_custom_command(
    OUTPUT ${CMAKE_CURRENT_BINARY_DIR}/wlr-screencopy-unstable-v1-client-protocol.c
    COMMAND ${WAYLAND_SCANNER} private-code ${SCREENCOPY_XML} ${CMAKE_CURRENT_BINARY_DIR}/wlr-screencopy-unstable-v1-client-protocol.c
    DEPENDS ${SCREENCOPY_XML}
)

# Generate wlr-layer-shell-unstable-v1 client header for anchor enum constants
set(LAYER_SHELL_XML "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/protocols/wlr-layer-shell-unstable-v1.xml")
add_custom_command(
    OUTPUT ${CMAKE_CURRENT_BINARY_DIR}/wlr-layer-shell-unstable-v1-client-protocol.h
    COMMAND ${WAYLAND_SCANNER} client-header ${LAYER_SHELL_XML} ${CMAKE_CURRENT_BINARY_DIR}/wlr-layer-shell-unstable-v1-client-protocol.h
    DEPENDS ${LAYER_SHELL_XML}
)

# Shared capture & I/O library (reused by miqucolorpicker)
add_library(miqushot_capture STATIC
    src/capture/screencopy.cpp
    src/capture/ipc_windows.cpp
    src/capture/image_io.cpp
    ${CMAKE_CURRENT_BINARY_DIR}/wlr-screencopy-unstable-v1-client-protocol.c
    ${CMAKE_CURRENT_BINARY_DIR}/wlr-screencopy-unstable-v1-client-protocol.h
    ${CMAKE_CURRENT_BINARY_DIR}/wlr-layer-shell-unstable-v1-client-protocol.h
)

target_include_directories(miqushot_capture PUBLIC
    ${CMAKE_CURRENT_SOURCE_DIR}/src
    ${CMAKE_CURRENT_BINARY_DIR}
)

if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/include")
    target_include_directories(miqushot_capture BEFORE PUBLIC "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/include")
endif()

target_link_libraries(miqushot_capture PUBLIC
    PkgConfig::MIQUTOOLKIT
    PkgConfig::WAYLAND_CLIENT
    PkgConfig::CAIRO
    PkgConfig::PANGOCAIRO
    PkgConfig::GDK_PIXBUF
    PkgConfig::XKBCOMMON
)

add_executable(miqushot
    src/main.cpp
    src/config/shot_config.cpp
    src/editor/annotations.cpp
    src/ui/shot_overlay.cpp
    src/ui/pin_window.cpp
)

target_link_libraries(miqushot PRIVATE
    miqushot_capture
    stdc++fs
)

if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/build/libmiqutoolkit.so")
    target_link_libraries(miqushot PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/build/libmiqutoolkit.so")
endif()

target_compile_options(miqushot PRIVATE
    -Wall -Wextra -Wpedantic
    -Wno-unused-parameter
)

include(GNUInstallDirs)
install(TARGETS miqushot RUNTIME DESTINATION ${CMAKE_INSTALL_BINDIR})
install(FILES assets/miqushot.conf DESTINATION ${CMAKE_INSTALL_DATADIR}/miqushot)
install(FILES assets/miqushot.desktop DESTINATION ${CMAKE_INSTALL_DATADIR}/applications)
install(FILES assets/miqushot.svg DESTINATION ${CMAKE_INSTALL_DATADIR}/icons/hicolor/scalable/apps)

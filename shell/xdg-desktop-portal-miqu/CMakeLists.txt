cmake_minimum_required(VERSION 3.20)
project(xdg-desktop-portal-miqu LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_EXPORT_COMPILE_COMMANDS ON)

set(CMAKE_INSTALL_RPATH "${CMAKE_INSTALL_PREFIX}/lib;$ORIGIN/../lib")
set(CMAKE_BUILD_WITH_INSTALL_RPATH TRUE)

find_package(PkgConfig REQUIRED)
if(NOT TARGET PkgConfig::MIQUTOOLKIT)
    pkg_check_modules(MIQUTOOLKIT REQUIRED IMPORTED_TARGET miqutoolkit)
endif()
pkg_check_modules(LIBSYSTEMD REQUIRED IMPORTED_TARGET libsystemd)

set(MIQUFILES_SHARED_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../apps/miqufiles/src")

add_executable(xdg-desktop-portal-miqu
    src/main.cpp
    src/dbus_service.cpp
    src/file_chooser_window.cpp
    "${MIQUFILES_SHARED_DIR}/explorer_view.cpp"
    "${MIQUFILES_SHARED_DIR}/files_model.cpp"
    "${MIQUFILES_SHARED_DIR}/preview_files.cpp"
    "${MIQUFILES_SHARED_DIR}/context_menu.cpp"
    "${MIQUFILES_SHARED_DIR}/file_actions.cpp"
    "${MIQUFILES_SHARED_DIR}/udisks2_client.cpp"
    "${MIQUFILES_SHARED_DIR}/search_controls.cpp"
    "${MIQUFILES_SHARED_DIR}/nav_controls.cpp"
)

target_include_directories(xdg-desktop-portal-miqu PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}/src"
    "${MIQUFILES_SHARED_DIR}"
)

target_link_libraries(xdg-desktop-portal-miqu PRIVATE
    PkgConfig::MIQUTOOLKIT
    PkgConfig::LIBSYSTEMD
    stdc++fs
    pthread
)

if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/build/libmiqutoolkit.so")
    target_link_libraries(xdg-desktop-portal-miqu PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/build/libmiqutoolkit.so")
elseif(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../miqutoolkit/build/libmiqutoolkit.so")
    target_link_libraries(xdg-desktop-portal-miqu PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../miqutoolkit/build/libmiqutoolkit.so")
endif()

if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/include")
    target_include_directories(xdg-desktop-portal-miqu BEFORE PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/include")
elseif(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../miqutoolkit/include")
    target_include_directories(xdg-desktop-portal-miqu BEFORE PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../miqutoolkit/include")
endif()

target_compile_options(xdg-desktop-portal-miqu PRIVATE
    -Wall -Wextra -Wpedantic
    -Wno-unused-parameter
)

include(GNUInstallDirs)
install(TARGETS xdg-desktop-portal-miqu RUNTIME DESTINATION ${CMAKE_INSTALL_BINDIR})
install(FILES assets/miqu.portal DESTINATION ${CMAKE_INSTALL_DATADIR}/xdg-desktop-portal/portals)
install(FILES assets/org.freedesktop.impl.portal.desktop.miqu.service DESTINATION ${CMAKE_INSTALL_DATADIR}/dbus-1/services)
install(FILES assets/xdg-desktop-portal-miqu.service DESTINATION ${CMAKE_INSTALL_PREFIX}/lib/systemd/user)

cmake_minimum_required(VERSION 3.20)
project(miqubar LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_EXPORT_COMPILE_COMMANDS ON)

# Configure RPATH so the executable always finds libmiqutoolkit.so
set(CMAKE_INSTALL_RPATH "${CMAKE_INSTALL_PREFIX}/lib;$ORIGIN/../lib")
set(CMAKE_BUILD_WITH_INSTALL_RPATH TRUE)

find_package(PkgConfig REQUIRED)
if(NOT TARGET PkgConfig::MIQUTOOLKIT)
    pkg_check_modules(MIQUTOOLKIT REQUIRED IMPORTED_TARGET miqutoolkit)
endif()

add_executable(miqubar
    src/main.cpp
    src/config/bar_config.cpp
    src/core/bar_window.cpp
    src/modules/start_button.cpp
    src/modules/workspace_button.cpp
    src/modules/search_button.cpp
    src/modules/taskbar.cpp
    src/modules/sys_modules.cpp
    src/modules/media_module.cpp
    src/popups/quick_settings_popup.cpp
    src/popups/brightness_popup.cpp
    src/popups/network_popup.cpp
    src/popups/bluetooth_popup.cpp
    src/popups/calendar_popup.cpp
    src/popups/power_popup.cpp
    src/popups/media_popup.cpp
    src/backend/audio_backend.cpp
    src/backend/backlight_backend.cpp
)

target_include_directories(miqubar PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}/src"
)

# When built standalone (outside the root monorepo CMakeLists.txt),
# pull in the static shared/desktop libraries directly so miqubar stays
# self-contained at build time without extra installed packages.
set(_MIQU_SHARED_DESKTOP_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../shared/desktop")
foreach(_lib miquproc miquwifi miqubluetooth miquaudio miqubacklight miqubattery)
    if(NOT TARGET ${_lib} AND EXISTS "${_MIQU_SHARED_DESKTOP_DIR}/${_lib}/CMakeLists.txt")
        add_subdirectory("${_MIQU_SHARED_DESKTOP_DIR}/${_lib}" "${CMAKE_CURRENT_BINARY_DIR}/shared_desktop/${_lib}")
    endif()
endforeach()

target_link_libraries(miqubar PRIVATE
    miquproc
    miquwifi
    miqubluetooth
    miquaudio
    miqubacklight
    miqubattery
    PkgConfig::MIQUTOOLKIT
    stdc++fs
    pthread
)

if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/build/libmiqutoolkit.so")
    target_link_libraries(miqubar PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/build/libmiqutoolkit.so")
elseif(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../miqutoolkit/build/libmiqutoolkit.so")
    target_link_libraries(miqubar PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../miqutoolkit/build/libmiqutoolkit.so")
endif()

if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/include")
    target_include_directories(miqubar BEFORE PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/include")
elseif(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../miqutoolkit/include")
    target_include_directories(miqubar BEFORE PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../miqutoolkit/include")
endif()

target_compile_options(miqubar PRIVATE
    -Wall -Wextra -Wpedantic
    -Wno-unused-parameter
)

include(GNUInstallDirs)
install(TARGETS miqubar RUNTIME DESTINATION ${CMAKE_INSTALL_BINDIR})
install(FILES assets/miqubar.conf DESTINATION ${CMAKE_INSTALL_DATADIR}/miqubar)

cmake_minimum_required(VERSION 3.20)
project(miqusession LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_EXPORT_COMPILE_COMMANDS ON)

find_package(PkgConfig REQUIRED)
pkg_check_modules(WAYLAND_CLIENT REQUIRED IMPORTED_TARGET wayland-client)

include(GNUInstallDirs)

add_executable(miqusession
    src/main.cpp
    src/config.cpp
    src/supervisor.cpp
)

target_include_directories(miqusession PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/src
)

target_link_libraries(miqusession PRIVATE
    PkgConfig::WAYLAND_CLIENT
)

target_compile_definitions(miqusession PRIVATE
    MIQUSESSION_SYS_CONF="${CMAKE_INSTALL_FULL_DATADIR}/miqusession/miqusession.conf"
)

target_compile_options(miqusession PRIVATE
    -Wall -Wextra -Wpedantic
    -Wno-unused-parameter
)

install(TARGETS miqusession RUNTIME DESTINATION ${CMAKE_INSTALL_BINDIR})
install(FILES assets/miqusession.conf DESTINATION ${CMAKE_INSTALL_DATADIR}/miqusession)

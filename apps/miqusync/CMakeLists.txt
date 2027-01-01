cmake_minimum_required(VERSION 3.20)
project(miqusync LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_EXPORT_COMPILE_COMMANDS ON)

set(CMAKE_INSTALL_RPATH "${CMAKE_INSTALL_PREFIX}/lib;$ORIGIN/../lib")
set(CMAKE_BUILD_WITH_INSTALL_RPATH TRUE)

find_package(PkgConfig REQUIRED)
find_package(Threads REQUIRED)
find_package(OpenSSL REQUIRED)

if(NOT TARGET PkgConfig::MIQUTOOLKIT)
    pkg_check_modules(MIQUTOOLKIT REQUIRED IMPORTED_TARGET miqutoolkit)
endif()

# Headless background daemon (owns SyncEngine, mTLS, pairing, clipboard, file receive)
add_executable(miqusyncd
    src/miqusyncd_main.cpp
    src/sync_protocol.cpp
)

target_include_directories(miqusyncd PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/src
    ${CMAKE_CURRENT_SOURCE_DIR}/../../shared/crossplatform/miquai/include
)

target_link_libraries(miqusyncd PRIVATE
    PkgConfig::MIQUTOOLKIT
    Threads::Threads
    OpenSSL::SSL
    OpenSSL::Crypto
    stdc++fs
)

# Thin GUI frontend (talks to miqusyncd over $XDG_RUNTIME_DIR/miqusync.sock — no OpenSSL or sockets!)
add_executable(miqusync
    src/main.cpp
    src/miqusync_app.cpp
    src/sync_ipc_client.cpp
)

target_include_directories(miqusync PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/src
    ${CMAKE_CURRENT_SOURCE_DIR}/../../shared/crossplatform/miquai/include
)

target_link_libraries(miqusync PRIVATE
    PkgConfig::MIQUTOOLKIT
    Threads::Threads
    stdc++fs
)

foreach(tgt miqusyncd miqusync)
    if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/build/libmiqutoolkit.so")
        target_link_libraries(${tgt} PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/build/libmiqutoolkit.so")
    elseif(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../miqutoolkit/build/libmiqutoolkit.so")
        target_link_libraries(${tgt} PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../miqutoolkit/build/libmiqutoolkit.so")
    endif()

    if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/include")
        target_include_directories(${tgt} BEFORE PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/include")
    elseif(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../miqutoolkit/include")
        target_include_directories(${tgt} BEFORE PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../miqutoolkit/include")
    endif()

    target_compile_options(${tgt} PRIVATE
        -Wall -Wextra -Wpedantic
        -Wno-unused-parameter
    )
endforeach()

include(GNUInstallDirs)
install(TARGETS miqusyncd miqusync RUNTIME DESTINATION ${CMAKE_INSTALL_BINDIR})
install(FILES assets/miqusync.conf DESTINATION ${CMAKE_INSTALL_DATADIR}/miqusync)
install(FILES assets/miqusync.desktop DESTINATION ${CMAKE_INSTALL_DATADIR}/applications)
install(FILES assets/miqusyncd.service DESTINATION ${CMAKE_INSTALL_PREFIX}/lib/systemd/user)

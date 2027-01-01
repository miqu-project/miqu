cmake_minimum_required(VERSION 3.20)
project(miquthalamus LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_EXPORT_COMPILE_COMMANDS ON)

set(CMAKE_INSTALL_RPATH "${CMAKE_INSTALL_PREFIX}/lib;$ORIGIN/../lib")
set(CMAKE_BUILD_WITH_INSTALL_RPATH TRUE)

find_package(PkgConfig REQUIRED)
find_package(Threads REQUIRED)

if(NOT TARGET PkgConfig::MIQUTOOLKIT)
    pkg_check_modules(MIQUTOOLKIT REQUIRED IMPORTED_TARGET miqutoolkit)
endif()
pkg_check_modules(CURL REQUIRED IMPORTED_TARGET libcurl)

add_executable(miquthalamus
    src/main.cpp
    src/thalamus_config.cpp
    src/ai_client.cpp
    src/command_router.cpp
    src/single_instance.cpp
    src/thalamus_app.cpp
)

target_include_directories(miquthalamus PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/src
)

# When built standalone (outside the root monorepo CMakeLists.txt),
# pull in the static shared/crossplatform libraries directly.
set(_MIQU_SHARED_CROSS_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../shared/crossplatform")
foreach(_lib miquai miqulocation)
    if(NOT TARGET ${_lib} AND EXISTS "${_MIQU_SHARED_CROSS_DIR}/${_lib}/CMakeLists.txt")
        add_subdirectory("${_MIQU_SHARED_CROSS_DIR}/${_lib}" "${CMAKE_CURRENT_BINARY_DIR}/shared_crossplatform/${_lib}")
    endif()
endforeach()

target_link_libraries(miquthalamus PRIVATE
    miquai
    miqulocation
    PkgConfig::MIQUTOOLKIT
    PkgConfig::CURL
    Threads::Threads
)

# Local in-tree dev tree fallback
if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/build/libmiqutoolkit.so")
    target_link_libraries(miquthalamus PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/build/libmiqutoolkit.so")
elseif(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../miqutoolkit/build/libmiqutoolkit.so")
    target_link_libraries(miquthalamus PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../miqutoolkit/build/libmiqutoolkit.so")
endif()

if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/include")
    target_include_directories(miquthalamus BEFORE PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/include")
elseif(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../miqutoolkit/include")
    target_include_directories(miquthalamus BEFORE PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../miqutoolkit/include")
endif()

target_compile_options(miquthalamus PRIVATE
    -Wall -Wextra -Wpedantic
    -Wno-unused-parameter
)

include(GNUInstallDirs)
install(TARGETS miquthalamus RUNTIME DESTINATION ${CMAKE_INSTALL_BINDIR})
install(FILES assets/miquthalamus.conf DESTINATION ${CMAKE_INSTALL_DATADIR}/miquthalamus)
install(FILES assets/miquthalamus.desktop DESTINATION ${CMAKE_INSTALL_DATADIR}/applications)
install(FILES assets/miquthalamus.svg DESTINATION ${CMAKE_INSTALL_DATADIR}/icons/hicolor/scalable/apps)

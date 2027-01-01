cmake_minimum_required(VERSION 3.20)
project(miqurecitation LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_EXPORT_COMPILE_COMMANDS ON)

set(CMAKE_INSTALL_RPATH "${CMAKE_INSTALL_PREFIX}/lib;$ORIGIN/../lib")
set(CMAKE_BUILD_WITH_INSTALL_RPATH TRUE)

find_package(PkgConfig REQUIRED)
find_package(Threads REQUIRED)
find_package(SQLite3 REQUIRED)

if(NOT TARGET PkgConfig::MIQUTOOLKIT)
    pkg_check_modules(MIQUTOOLKIT REQUIRED IMPORTED_TARGET miqutoolkit)
endif()

# When built standalone (outside the root monorepo CMakeLists.txt),
# pull in miquonnx and miquai directly.
set(_MIQU_SHARED_CROSS_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../shared/crossplatform")
foreach(_lib miquonnx miquai)
    if(NOT TARGET ${_lib} AND EXISTS "${_MIQU_SHARED_CROSS_DIR}/${_lib}/CMakeLists.txt")
        add_subdirectory("${_MIQU_SHARED_CROSS_DIR}/${_lib}" "${CMAKE_CURRENT_BINARY_DIR}/shared_crossplatform/${_lib}")
    endif()
endforeach()

if(NOT TARGET miquonnx)
    message(FATAL_ERROR "miquonnx target not found. Configure from the monorepo root.")
endif()

if(NOT EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../../shared/crossplatform/miquonnx/third_party/include/onnxruntime_c_api.h")
    message(FATAL_ERROR
        "Missing ONNX Runtime headers for miqurecitation.\n"
        "Run: ${CMAKE_CURRENT_SOURCE_DIR}/../../shared/crossplatform/miquonnx/fetch_onnxruntime.sh")
endif()

add_executable(miqurecitation
    src/main.cpp
    src/semantic_search.cpp
)

target_include_directories(miqurecitation PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/src
)

target_link_libraries(miqurecitation PRIVATE
    miquonnx
    miquai
    SQLite3::SQLite3
    PkgConfig::MIQUTOOLKIT
    Threads::Threads
)

# Local in-tree dev tree fallback
if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/build/libmiqutoolkit.so")
    target_link_libraries(miqurecitation PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/build/libmiqutoolkit.so")
elseif(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../miqutoolkit/build/libmiqutoolkit.so")
    target_link_libraries(miqurecitation PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../miqutoolkit/build/libmiqutoolkit.so")
endif()

if(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/include")
    target_include_directories(miqurecitation BEFORE PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../../miqutoolkit/include")
elseif(EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/../miqutoolkit/include")
    target_include_directories(miqurecitation BEFORE PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/../miqutoolkit/include")
endif()

if(DEFINED MIQUONNX_LIB_DIR)
    set_target_properties(miqurecitation PROPERTIES
        BUILD_RPATH "${MIQUONNX_LIB_DIR}"
        INSTALL_RPATH "${CMAKE_INSTALL_PREFIX}/lib;$ORIGIN/../lib"
    )
endif()

target_compile_definitions(miqurecitation PRIVATE
    MIQURECITATION_REPO_ROOT="${CMAKE_CURRENT_SOURCE_DIR}/../.."
)

target_compile_options(miqurecitation PRIVATE
    -Wall -Wextra -Wpedantic
    -Wno-unused-parameter
)

include(GNUInstallDirs)
install(TARGETS miqurecitation RUNTIME DESTINATION ${CMAKE_INSTALL_BINDIR})
install(FILES assets/miqurecitation.conf DESTINATION ${CMAKE_INSTALL_DATADIR}/miqurecitation)
install(FILES assets/miqurecitation.desktop DESTINATION ${CMAKE_INSTALL_DATADIR}/applications)

set(MIQURECITATION_MOBILE_ASSETS "${CMAKE_CURRENT_SOURCE_DIR}/../../mobile/recitation/app/src/main/assets")
if(EXISTS "${MIQURECITATION_MOBILE_ASSETS}/databases/quran.db")
    install(FILES "${MIQURECITATION_MOBILE_ASSETS}/databases/quran.db"
        DESTINATION "${CMAKE_INSTALL_DATADIR}/miqurecitation")
endif()
if(EXISTS "${MIQURECITATION_MOBILE_ASSETS}/embeddings/verses_english.bin")
    install(FILES "${MIQURECITATION_MOBILE_ASSETS}/embeddings/verses_english.bin"
        DESTINATION "${CMAKE_INSTALL_DATADIR}/miqurecitation")
endif()
if(EXISTS "${MIQURECITATION_MOBILE_ASSETS}/model/model_int8.onnx"
   AND EXISTS "${MIQURECITATION_MOBILE_ASSETS}/model/vocab.txt")
    install(FILES
        "${MIQURECITATION_MOBILE_ASSETS}/model/model_int8.onnx"
        "${MIQURECITATION_MOBILE_ASSETS}/model/vocab.txt"
        DESTINATION "${CMAKE_INSTALL_DATADIR}/miqu/models/recitation")
endif()

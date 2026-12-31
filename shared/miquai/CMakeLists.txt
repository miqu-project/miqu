cmake_minimum_required(VERSION 3.20)
project(miquai LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

find_package(PkgConfig REQUIRED)
pkg_check_modules(CURL REQUIRED IMPORTED_TARGET libcurl)

add_library(miquai STATIC
    src/miquai.cpp
)

target_include_directories(miquai
    PUBLIC
        "${CMAKE_CURRENT_SOURCE_DIR}/include"
    PRIVATE
        "${CMAKE_CURRENT_SOURCE_DIR}/src"
)

target_link_libraries(miquai PUBLIC PkgConfig::CURL)
target_compile_options(miquai PRIVATE -Wall -Wextra -Wpedantic -Wno-unused-parameter)

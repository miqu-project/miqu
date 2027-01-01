cmake_minimum_required(VERSION 3.20)
project(miquwifi LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

add_library(miquwifi STATIC
    src/wifi_nmcli.cpp
)

target_include_directories(miquwifi
    PUBLIC
        "${CMAKE_CURRENT_SOURCE_DIR}/include"
)

target_link_libraries(miquwifi
    PUBLIC
        miquproc
)

target_compile_options(miquwifi PRIVATE -Wall -Wextra -Wpedantic -Wno-unused-parameter)

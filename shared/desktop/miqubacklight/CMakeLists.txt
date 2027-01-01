cmake_minimum_required(VERSION 3.20)
project(miqubacklight LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

add_library(miqubacklight STATIC
    src/backlight.cpp
)

target_include_directories(miqubacklight
    PUBLIC
        "${CMAKE_CURRENT_SOURCE_DIR}/include"
)

target_link_libraries(miqubacklight
    PUBLIC
        miquproc
)

target_compile_options(miqubacklight PRIVATE -Wall -Wextra -Wpedantic -Wno-unused-parameter)

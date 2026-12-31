cmake_minimum_required(VERSION 3.20)
project(miqulocation LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

add_library(miqulocation STATIC
    src/miqulocation.cpp
)

target_include_directories(miqulocation
    PUBLIC
        "${CMAKE_CURRENT_SOURCE_DIR}/include"
)

target_compile_options(miqulocation PRIVATE -Wall -Wextra -Wpedantic -Wno-unused-parameter)

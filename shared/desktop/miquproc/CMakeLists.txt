cmake_minimum_required(VERSION 3.20)
project(miquproc LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

add_library(miquproc STATIC
    src/process_utils.cpp
)

target_include_directories(miquproc
    PUBLIC
        "${CMAKE_CURRENT_SOURCE_DIR}/include"
)

target_compile_options(miquproc PRIVATE -Wall -Wextra -Wpedantic -Wno-unused-parameter)

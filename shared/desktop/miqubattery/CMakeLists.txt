cmake_minimum_required(VERSION 3.20)
project(miqubattery LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

add_library(miqubattery STATIC
    src/battery.cpp
)

target_include_directories(miqubattery
    PUBLIC
        "${CMAKE_CURRENT_SOURCE_DIR}/include"
)

target_compile_options(miqubattery PRIVATE -Wall -Wextra -Wpedantic -Wno-unused-parameter)

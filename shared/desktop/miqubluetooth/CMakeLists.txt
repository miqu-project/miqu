cmake_minimum_required(VERSION 3.20)
project(miqubluetooth LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

add_library(miqubluetooth STATIC
    src/bluetooth_cli.cpp
)

target_include_directories(miqubluetooth
    PUBLIC
        "${CMAKE_CURRENT_SOURCE_DIR}/include"
)

target_link_libraries(miqubluetooth
    PUBLIC
        miquproc
)

target_compile_options(miqubluetooth PRIVATE -Wall -Wextra -Wpedantic -Wno-unused-parameter)

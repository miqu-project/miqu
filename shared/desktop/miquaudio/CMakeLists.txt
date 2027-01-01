cmake_minimum_required(VERSION 3.20)
project(miquaudio LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

add_library(miquaudio STATIC
    src/audio_wpctl.cpp
)

target_include_directories(miquaudio
    PUBLIC
        "${CMAKE_CURRENT_SOURCE_DIR}/include"
)

target_link_libraries(miquaudio
    PUBLIC
        miquproc
)

target_compile_options(miquaudio PRIVATE -Wall -Wextra -Wpedantic -Wno-unused-parameter)

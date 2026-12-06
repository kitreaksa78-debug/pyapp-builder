cmake_minimum_required(VERSION 3.22.1)
project(poollive LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(poollive SHARED
    aim_math.cpp
    live_config.cpp
    process_mem.cpp
    game_state.cpp
    jni_bridge.cpp
)
target_compile_options(poollive PRIVATE -O2 -Wall -Wextra)

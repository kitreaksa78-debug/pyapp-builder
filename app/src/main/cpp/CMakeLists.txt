cmake_minimum_required(VERSION 3.22.1)
project(pool_reader LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

add_library(pool_reader SHARED
    src/offset_config.cpp
    src/trajectory_solver.cpp
    src/memory_reader.cpp
    src/jni_bridge.cpp
)

target_include_directories(pool_reader PRIVATE include)

target_compile_options(pool_reader PRIVATE
    -Wall
    -Wextra
    -Werror
)

find_library(log-lib log)
target_link_libraries(pool_reader PRIVATE ${log-lib})

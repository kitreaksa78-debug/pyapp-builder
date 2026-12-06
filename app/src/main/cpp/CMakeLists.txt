cmake_minimum_required(VERSION 3.22.1)
project("rebase_live_guideline" LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(rebase_live_guideline SHARED
    aim_math.cpp
    live_memory_guideline.cpp
    internal_hook.cpp
)

target_include_directories(rebase_live_guideline PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})
target_compile_options(rebase_live_guideline PRIVATE -O2 -Wall -Wextra)

find_library(log-lib log)
target_link_libraries(rebase_live_guideline PRIVATE ${log-lib})

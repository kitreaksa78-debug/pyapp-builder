cmake_minimum_required(VERSION 3.22.1)
project("rebase_internal_aim" LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(rebase_aim SHARED
    aim_math.cpp
    internal_hook.cpp
)

target_include_directories(rebase_aim PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})
target_compile_options(rebase_aim PRIVATE -O2 -Wall -Wextra)

find_library(log-lib log)
target_link_libraries(rebase_aim PRIVATE ${log-lib})

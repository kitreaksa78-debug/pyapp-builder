cmake_minimum_required(VERSION 3.22.1)
project(umbra_engine LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(umbra_engine SHARED umbra_engine.cpp)
target_link_libraries(umbra_engine log)

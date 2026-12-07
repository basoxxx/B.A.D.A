cmake_minimum_required(VERSION 3.22.1)
project(rapstudio LANGUAGES CXX)

find_package(oboe REQUIRED CONFIG)

add_library(rapstudio SHARED engine.cpp)
target_compile_options(rapstudio PRIVATE -O3 -ffast-math -Wall)
target_link_libraries(rapstudio oboe::oboe log)

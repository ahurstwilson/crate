cmake_minimum_required(VERSION 3.22.1)
project(crate_audio LANGUAGES CXX)

find_package(oboe REQUIRED CONFIG)

add_library(crate_audio SHARED engine.cpp)
target_compile_features(crate_audio PRIVATE cxx_std_17)
target_link_libraries(crate_audio oboe::oboe log)

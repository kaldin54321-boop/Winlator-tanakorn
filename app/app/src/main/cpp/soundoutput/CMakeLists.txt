cmake_minimum_required(VERSION 3.22.1)

project(SoundOutputShim)

add_library(soundoutputshim SHARED sound_output_shim.c)

target_link_libraries(soundoutputshim log aaudio dl)

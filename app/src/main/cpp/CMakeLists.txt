cmake_minimum_required(VERSION 3.22.1)
project(tinyasr_jni LANGUAGES C)

# Prebuilt static Rust library produced by cargo-ndk in CI
add_library(tinyasr STATIC IMPORTED)
set_target_properties(tinyasr PROPERTIES
    IMPORTED_LOCATION "${CMAKE_CURRENT_SOURCE_DIR}/prebuilt/${ANDROID_ABI}/libtinyasr.a"
)

add_library(tinyasr_jni SHARED
    tinyasr_jni.c
)

target_include_directories(tinyasr_jni PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}/include"
)

target_compile_options(tinyasr_jni PRIVATE -O3 -Wall -Wextra)

find_library(log-lib log)

# Link tinyasr static lib plus standard Android / C / math libraries used by Rust std
target_link_libraries(tinyasr_jni
    tinyasr
    ${log-lib}
    m
    dl
    c
)

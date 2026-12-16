cmake_minimum_required(VERSION 3.22)
project(bgjs C)

set(CMAKE_C_STANDARD 11)
add_library(bgjs SHARED
    quickjs/dtoa.c
    quickjs/libregexp.c
    quickjs/libunicode.c
    quickjs/quickjs.c
    quickjs_jni.c)
target_include_directories(bgjs PRIVATE quickjs)
target_compile_definitions(bgjs PRIVATE _GNU_SOURCE CONFIG_VERSION="0.18.0")
target_compile_options(bgjs PRIVATE -O2 -funsigned-char -Wno-everything)
target_link_libraries(bgjs log m)

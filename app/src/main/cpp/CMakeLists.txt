cmake_minimum_required(VERSION 3.22.1)
project(abt_heap_purge C)

add_library(abt_heap_purge SHARED native_heap_purge.c)
target_compile_options(abt_heap_purge PRIVATE -Wall -Wextra -Werror)
target_link_options(abt_heap_purge PRIVATE -Wl,-z,max-page-size=16384)

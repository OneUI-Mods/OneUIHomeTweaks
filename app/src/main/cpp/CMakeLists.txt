cmake_minimum_required(VERSION 3.22.1)
project(oneui_native C)

add_library(oneui_icon_upload SHARED launcher_icon_upload.c)
target_compile_options(oneui_icon_upload PRIVATE -Wall -Wextra -Werror)
target_link_options(oneui_icon_upload PRIVATE -Wl,-z,max-page-size=16384)
target_link_libraries(oneui_icon_upload PRIVATE android)

add_library(oneui_heap_purge SHARED native_heap_purge.c)
target_compile_options(oneui_heap_purge PRIVATE -Wall -Wextra -Werror)
target_link_options(oneui_heap_purge PRIVATE -Wl,-z,max-page-size=16384)

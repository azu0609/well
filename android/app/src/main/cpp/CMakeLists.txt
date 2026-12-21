cmake_minimum_required(VERSION 3.22)
project(dictation LANGUAGES C CXX)

set(TRANSCRIBE_BUILD_TESTS OFF)
set(TRANSCRIBE_BUILD_EXAMPLES OFF)
set(GGML_NATIVE OFF CACHE BOOL "")
add_compile_options(-O3)
add_subdirectory(${TRANSCRIBE_CPP} transcribe)
target_include_directories(transcribe PUBLIC ${TRANSCRIBE_CPP}/include)

add_library(dictation SHARED dictation.cpp)
target_link_libraries(dictation PRIVATE transcribe)

if(ANDROID_ABI STREQUAL "arm64-v8a")
    # Supply tuned CPU objects before the portable static archive, sharing the rest of the build.
    get_target_property(cpu_sources ggml-cpu SOURCES)
    get_target_property(cpu_dir ggml-cpu SOURCE_DIR)
    list(TRANSFORM cpu_sources PREPEND "${cpu_dir}/")
    add_library(dictation_dotprod SHARED dictation.cpp ${cpu_sources})
    target_include_directories(dictation_dotprod PRIVATE $<TARGET_PROPERTY:ggml-cpu,INCLUDE_DIRECTORIES>)
    target_compile_definitions(dictation_dotprod PRIVATE $<TARGET_PROPERTY:ggml-cpu,COMPILE_DEFINITIONS>)
    target_compile_options(dictation_dotprod PRIVATE -march=armv8.2-a+dotprod+fp16)
    target_link_libraries(dictation_dotprod PRIVATE transcribe)
endif()

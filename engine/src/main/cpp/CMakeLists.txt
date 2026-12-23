cmake_minimum_required(VERSION 3.22.1)
project(speakassist_engine C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POLICY_VERSION_MINIMUM 3.5)

# Un único ggml (el de llama.cpp) compartido por llama.cpp y whisper.cpp.
set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL ON CACHE BOOL "" FORCE)
set(GGML_CPU_REPACK ON CACHE BOOL "" FORCE)

if (ANDROID_ABI STREQUAL "arm64-v8a")
    # Variantes (dotprod / i8mm / SVE2 / SME) elegidas en tiempo de ejecución según la CPU.
    set(GGML_CPU_ALL_VARIANTS ON CACHE BOOL "" FORCE)
else()
    # x86_64 solo se usa en el emulador de desarrollo.
    set(GGML_CPU_ALL_VARIANTS OFF CACHE BOOL "" FORCE)
    foreach(f SSE42 AVX AVX2 FMA F16C BMI2)
        set(GGML_${f} ON CACHE BOOL "" FORCE)
    endforeach()
endif()

set(TP ${CMAKE_CURRENT_SOURCE_DIR}/third_party)

set(LLAMA_VERSION_MAJOR 1)
set(LLAMA_VERSION_BASE 1.2.0)
set(LLAMA_VERSION 1.2.0)
set(LLAMA_BUILD_COMMIT bbc3aab9)
set(GGML_BUILD_NUMBER 0)
set(GGML_BUILD_COMMIT bbc3aab9)
function(llama_add_compile_flags)
endfunction()

set(WHISPER_VERSION_MAJOR 1)
set(WHISPER_VERSION_BASE 1.9.6)
set(WHISPER_VERSION 1.9.6)

add_subdirectory(${TP}/llama.cpp/ggml ggml)
add_subdirectory(${TP}/llama.cpp/src llama)
find_package(Threads REQUIRED)
add_subdirectory(${TP}/whisper.cpp/src whisper EXCLUDE_FROM_ALL)
target_compile_definitions(whisper PRIVATE WHISPER_VERSION="${WHISPER_VERSION}")

# Android no admite bibliotecas con sufijo de versión.
foreach(t ggml ggml-base llama whisper)
    set_property(TARGET ${t} PROPERTY VERSION)
    set_property(TARGET ${t} PROPERTY SOVERSION)
endforeach()

add_library(speakassist SHARED common_jni.cpp llm_jni.cpp asr_jni.cpp)
target_compile_options(speakassist PRIVATE -Wall -Wextra -Wno-unused-parameter)
target_link_libraries(speakassist PRIVATE llama whisper ggml log)

cmake_minimum_required(VERSION 3.22.1)
project(securekeyboard_asr LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# whisper.cpp is a git submodule pinned to a reviewed release tag (see third_party/README.md).
set(WHISPER_DIR ${CMAKE_CURRENT_LIST_DIR}/../../../../third_party/whisper.cpp)
if(NOT EXISTS ${WHISPER_DIR}/CMakeLists.txt)
    message(FATAL_ERROR "whisper.cpp submodule missing. Run: git submodule update --init --recursive")
endif()

# AGP defaults to a Debug CMake build; inference in Debug is unusably slow, so always optimize.
set(CMAKE_BUILD_TYPE Release CACHE STRING "" FORCE)

# arm64 phones get the Cortex-A75 kernels. x86_64 (the emulator test APK) must not.
option(SK_ARM64_BASELINE "CI test APK only: plain armv8-a for the emulator's arm64 translator" OFF)
if(ANDROID_ABI STREQUAL "arm64-v8a")
    if(SK_ARM64_BASELINE)
        set(GGML_CPU_ARM_ARCH "armv8-a" CACHE STRING "" FORCE)
    else()
        set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "" FORCE)
    endif()
endif()

# Hardening for the JNI library and the bundled whisper.cpp objects.
add_compile_options(-fstack-protector-strong -D_FORTIFY_SOURCE=2)
add_link_options(-Wl,-z,relro -Wl,-z,now -Wl,-z,noexecstack)

add_subdirectory(${WHISPER_DIR} ${CMAKE_CURRENT_BINARY_DIR}/whisper)

add_library(securekeyboard_whisper SHARED whisper_jni.cpp whisper_decode.cpp)
target_include_directories(securekeyboard_whisper PRIVATE ${WHISPER_DIR}/include ${WHISPER_DIR}/ggml/include)
target_link_libraries(securekeyboard_whisper whisper)
target_link_options(securekeyboard_whisper PRIVATE -Wl,--gc-sections -Wl,-z,max-page-size=16384)

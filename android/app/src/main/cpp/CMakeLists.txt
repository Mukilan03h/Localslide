# Native engines: Chatterbox Turbo (ONNX Runtime C++ API) and llama.cpp, behind one JNI library.
# Third-party sources are fetched by Gradle (pinned and hash-checked) into THIRD_PARTY before this runs.
cmake_minimum_required(VERSION 3.22.1)
project(localslide LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

if(NOT DEFINED THIRD_PARTY)
    message(FATAL_ERROR "THIRD_PARTY is not set: run the Gradle build, which downloads the dependencies.")
endif()

# ---- llama.cpp, configured as in its own Android example ----
set(LLAMA_SRC ${THIRD_PARTY}/llama_cpp_python-0.3.38/vendor/llama.cpp)
set(BUILD_SHARED_LIBS ON CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON ON CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL ON CACHE BOOL "" FORCE)
set(GGML_CPU_ALL_VARIANTS ON CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
if(ANDROID_ABI STREQUAL "arm64-v8a")
    set(GGML_SYSTEM_ARCH "ARM")
    set(GGML_CPU_KLEIDIAI ON CACHE BOOL "" FORCE)
    set(GGML_OPENMP ON CACHE BOOL "" FORCE)
else()
    set(GGML_SYSTEM_ARCH "x86")
    set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "" FORCE)
    set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
endif()
add_subdirectory(${LLAMA_SRC} build-llama)

# ---- ONNX Runtime: headers from the official package, library from sherpa-onnx (one copy in the app) ----
set(ORT_INCLUDE ${THIRD_PARTY}/onnxruntime/headers)
add_library(onnxruntime SHARED IMPORTED)
set_target_properties(onnxruntime PROPERTIES IMPORTED_LOCATION ${THIRD_PARTY}/sherpa/jni/${ANDROID_ABI}/libonnxruntime.so)

add_library(localslide SHARED jni.cpp tts.cpp llm.cpp wm.cpp)
target_include_directories(localslide PRIVATE ${ORT_INCLUDE} ${LLAMA_SRC}/include ${LLAMA_SRC}/common ${LLAMA_SRC}/ggml/include)
target_compile_options(localslide PRIVATE -O3 -Wno-deprecated-declarations)
target_link_libraries(localslide onnxruntime llama llama-common android log)

# llama.cpp loads its CPU backend at run time (one library per arm64 feature level); build them all with the app.
foreach(v android_armv8.0_1 android_armv8.2_1 android_armv8.2_2 android_armv8.6_1 android_armv9.0_1 android_armv9.2_1 android_armv9.2_2)
    if (TARGET ggml-cpu-${v})
        add_dependencies(localslide ggml-cpu-${v})
    endif()
endforeach()

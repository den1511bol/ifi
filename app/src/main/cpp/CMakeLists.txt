# IFI — developer: @yfeeeee
# Нативный слой: llama.cpp (зафиксированный тег) + JNI-обёртка.
cmake_minimum_required(VERSION 3.22)
project("ifi-llm" LANGUAGES C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

include(FetchContent)
set(FETCHCONTENT_QUIET OFF)

# Версия llama.cpp зафиксирована для воспроизводимой сборки.
FetchContent_Declare(
    llama
    GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
    GIT_TAG        b12823
    GIT_SHALLOW    TRUE
)
FetchContent_MakeAvailable(llama)

add_library(ifi-llm SHARED ifi_llm.cpp)

target_include_directories(ifi-llm PRIVATE
    ${llama_SOURCE_DIR}
    ${llama_SOURCE_DIR}/common
    ${llama_SOURCE_DIR}/include
    ${llama_SOURCE_DIR}/ggml/include)

target_link_libraries(ifi-llm llama llama-common android log)

cmake_minimum_required(VERSION 3.16)
project(m3u8download C)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)
set(CMAKE_C_EXTENSIONS OFF)

if(NOT CMAKE_BUILD_TYPE)
    set(CMAKE_BUILD_TYPE Release)
endif()

# Homebrew OpenSSL is keg-only on macOS.
if(APPLE)
    if(EXISTS "/opt/homebrew/opt/openssl@3")
        set(OPENSSL_ROOT_DIR "/opt/homebrew/opt/openssl@3" CACHE PATH "OpenSSL root")
    elseif(EXISTS "/opt/homebrew/opt/openssl")
        set(OPENSSL_ROOT_DIR "/opt/homebrew/opt/openssl" CACHE PATH "OpenSSL root")
    elseif(EXISTS "/usr/local/opt/openssl@3")
        set(OPENSSL_ROOT_DIR "/usr/local/opt/openssl@3" CACHE PATH "OpenSSL root")
    elseif(EXISTS "/usr/local/opt/openssl")
        set(OPENSSL_ROOT_DIR "/usr/local/opt/openssl" CACHE PATH "OpenSSL root")
    endif()
    if(EXISTS "/opt/homebrew/opt/curl")
        list(APPEND CMAKE_PREFIX_PATH "/opt/homebrew/opt/curl")
    elseif(EXISTS "/usr/local/opt/curl")
        list(APPEND CMAKE_PREFIX_PATH "/usr/local/opt/curl")
    endif()
endif()

find_package(CURL REQUIRED)
find_package(OpenSSL REQUIRED)
find_package(Threads REQUIRED)

if(NOT TARGET CURL::libcurl)
    add_library(CURL::libcurl UNKNOWN IMPORTED)
    set_target_properties(CURL::libcurl PROPERTIES
        IMPORTED_LOCATION "${CURL_LIBRARIES}"
        INTERFACE_INCLUDE_DIRECTORIES "${CURL_INCLUDE_DIRS}")
endif()

add_library(m3u8core STATIC
    src/util.c
    src/urlutil.c
    src/parser.c
    src/crypto.c
    src/http.c
    src/download.c
    src/merge.c
    src/cli.c
)
target_include_directories(m3u8core PUBLIC ${CMAKE_CURRENT_SOURCE_DIR}/src)
target_link_libraries(m3u8core PUBLIC CURL::libcurl OpenSSL::Crypto Threads::Threads)
if(CURL_INCLUDE_DIRS)
    target_include_directories(m3u8core PUBLIC ${CURL_INCLUDE_DIRS})
endif()

add_executable(m3u8download src/main.c)
target_link_libraries(m3u8download PRIVATE m3u8core)

if(CMAKE_C_COMPILER_ID MATCHES "Clang|GNU")
    target_compile_options(m3u8core PRIVATE -Wall -Wextra -Wshadow)
    target_compile_options(m3u8download PRIVATE -Wall -Wextra -Wshadow)
endif()

enable_testing()

get_filename_component(M3U8_TESTDATA_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../testdata" ABSOLUTE)

add_executable(test_parser tests/test_parser.c)
target_link_libraries(test_parser PRIVATE m3u8core)
target_compile_definitions(test_parser PRIVATE TESTDATA_DIR="${M3U8_TESTDATA_DIR}")
add_test(NAME parser COMMAND test_parser)

add_executable(test_crypto tests/test_crypto.c)
target_link_libraries(test_crypto PRIVATE m3u8core)
add_test(NAME crypto COMMAND test_crypto)

add_executable(test_merge tests/test_merge.c)
target_link_libraries(test_merge PRIVATE m3u8core)
add_test(NAME merge COMMAND test_merge)

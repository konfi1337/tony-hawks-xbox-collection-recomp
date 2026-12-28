find_package(Python3 3.11 REQUIRED COMPONENTS Interpreter)

set(thug_profile "${REPO}/app/src/main/assets/compiler/config/thug-bringup.toml")
set(thug_layout "${REPO}/app/src/main/assets/compiler/config/xdk/5659/layout.toml")
set(thug_headers "${CMAKE_CURRENT_BINARY_DIR}/thug-host")
file(MAKE_DIRECTORY "${thug_headers}")
add_custom_command(OUTPUT "${thug_headers}/image_symbols.h"
    COMMAND "${Python3_EXECUTABLE}" "${REPO}/tools/image_symbols.py"
        "${thug_profile}" "${thug_headers}/image_symbols.h"
    DEPENDS "${REPO}/tools/image_symbols.py" "${thug_profile}" "${thug_layout}"
    VERBATIM)

set(thug_sources ${ALL_SOURCES})
list(REMOVE_ITEM thug_sources "${GAME}/game/hooks.cpp" "${GAME}/game/autosave.cpp")
add_library(thug_host SHARED ${thug_sources} "${NATIVE}/thug_host_hooks.cpp"
    "${thug_headers}/image_symbols.h")
target_include_directories(thug_host PRIVATE "${thug_headers}" "${NATIVE}/compat"
    "${SDK}/harness/compat" "${NATIVE}" "${GAME}" "${SDK}/runtime"
    "${CMAKE_CURRENT_BINARY_DIR}" "${glslang_SOURCE_DIR}")
target_include_directories(thug_host SYSTEM PRIVATE "${imgui_SOURCE_DIR}")
target_compile_definitions(thug_host PRIVATE MULTIGAME_THUG XBE_VERBOSE_LOG)
target_compile_options(thug_host PRIVATE -fno-strict-aliasing -fsigned-char)
target_link_libraries(thug_host PRIVATE SDL3::SDL3 tomlplusplus::tomlplusplus
    glslang glslang-default-resource-limits vulkan android log mediandk z dl)
target_link_options(thug_host PRIVATE -Wl,-z,max-page-size=16384 -Wl,-z,global)

find_package(Python3 3.11 REQUIRED COMPONENTS Interpreter)

set(thaw_profile "${REPO}/app/src/main/assets/compiler/config/thaw-bringup.toml")
set(thaw_layout "${REPO}/app/src/main/assets/compiler/config/xdk/5849/layout.toml")
set(thaw_headers "${CMAKE_CURRENT_BINARY_DIR}/thaw-host")
file(MAKE_DIRECTORY "${thaw_headers}")
add_custom_command(OUTPUT "${thaw_headers}/image_symbols.h"
    COMMAND "${Python3_EXECUTABLE}" "${REPO}/tools/image_symbols.py"
        "${thaw_profile}" "${thaw_headers}/image_symbols.h"
    DEPENDS "${REPO}/tools/image_symbols.py" "${thaw_profile}" "${thaw_layout}"
    VERBATIM)

set(thaw_sources ${ALL_SOURCES})
list(REMOVE_ITEM thaw_sources "${GAME}/game/hooks.cpp" "${GAME}/game/autosave.cpp")
add_library(thaw_host SHARED ${thaw_sources} "${NATIVE}/thaw_host_hooks.cpp"
    "${thaw_headers}/image_symbols.h")
target_include_directories(thaw_host PRIVATE "${thaw_headers}" "${NATIVE}/compat"
    "${SDK}/harness/compat" "${NATIVE}" "${GAME}" "${SDK}/runtime"
    "${CMAKE_CURRENT_BINARY_DIR}" "${glslang_SOURCE_DIR}")
target_include_directories(thaw_host SYSTEM PRIVATE "${imgui_SOURCE_DIR}")
target_compile_definitions(thaw_host PRIVATE MULTIGAME_THAW XBE_VERBOSE_LOG)
target_compile_options(thaw_host PRIVATE -fno-strict-aliasing -fsigned-char)
target_link_libraries(thaw_host PRIVATE SDL3::SDL3 tomlplusplus::tomlplusplus
    glslang glslang-default-resource-limits vulkan android log mediandk z dl)
target_link_options(thaw_host PRIVATE -Wl,-z,max-page-size=16384 -Wl,-z,global)

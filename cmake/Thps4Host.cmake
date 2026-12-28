# THPS4 uses a separate host from the pinned upstream source, with the same
# on-device guest loader, compiler and SDL library as THUG2.
find_package(Python3 3.11 REQUIRED COMPONENTS Interpreter)
FetchContent_Declare(thps4_upstream
    GIT_REPOSITORY https://github.com/UnknuwProjects/THPS4-Port-Android.git
    GIT_TAG 7627505b8cdbdaa09b6e0f486e06be1a43be123e)
FetchContent_Declare(thps4_sdk
    GIT_REPOSITORY https://github.com/UnknuwProjects/XboxXBERecomp.git
    GIT_TAG 1ee7d18290fae42e9c1e10c4fc73c3e6c6e8cb12)
foreach(dep IN ITEMS thps4_upstream thps4_sdk)
    FetchContent_GetProperties(${dep})
    if(NOT ${dep}_POPULATED)
        FetchContent_Populate(${dep})
    endif()
endforeach()

set(thps4_build_source "${CMAKE_CURRENT_BINARY_DIR}/thps4-host")
set(thps4_config "${REPO}/app/src/main/assets/compiler/config/thps4.toml")
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS
    "${REPO}/tools/prepare-thps4.py" "${REPO}/tools/image_symbols.py" "${GAME}/common/menu.cpp" "${thps4_config}"
    "${REPO}/app/src/main/assets/compiler/config/xdk/4928/layout.toml")
execute_process(COMMAND "${Python3_EXECUTABLE}" "${REPO}/tools/prepare-thps4.py"
    "${thps4_upstream_SOURCE_DIR}" "${thps4_build_source}" "${thps4_config}"
    "${thps4_sdk_SOURCE_DIR}/runtime/xdk/d3d8.cpp" "${GAME}/common/menu.cpp"
    COMMAND_ERROR_IS_FATAL ANY)
file(MAKE_DIRECTORY "${thps4_build_source}/src/app")
configure_file("${NATIVE}/thps4_linknet_compat.h" "${thps4_build_source}/src/app/linknet.h" COPYONLY)

file(GLOB thps4_platform "${thps4_build_source}/native/*.cpp")
list(FILTER thps4_platform EXCLUDE REGEX "/(stats|touch)\\.cpp$")
configure_file("${GAME}/common/controls.h" "${thps4_build_source}/src/common/controls.h" COPYONLY)
configure_file("${GAME}/common/autosave.h" "${thps4_build_source}/src/common/autosave.h" COPYONLY)
file(GLOB thps4_game "${thps4_build_source}/src/*/*.cpp")
set(thps4_runtime ${RUNTIME_SOURCES})
list(FILTER thps4_runtime EXCLUDE REGEX "/xdk/d3d8\\.cpp$")
list(APPEND thps4_runtime "${thps4_build_source}/d3d8.cpp")
set(thps4_adapter "${NATIVE}/game_code.cpp" "${NATIVE}/xbox_image.cpp" "${NATIVE}/stats.cpp"
    "${NATIVE}/touch.cpp" "${NATIVE}/thps4_settings.cpp" "${NATIVE}/control_transfer.cpp" "${GAME}/game/thps4_autosave.cpp")
add_library(thps4_host SHARED ${thps4_platform} ${thps4_game} ${thps4_runtime}
    ${thps4_adapter} ${IMGUI_SOURCES})
target_include_directories(thps4_host PRIVATE "${thps4_build_source}/native/compat"
    "${SDK}/harness/compat" "${thps4_build_source}/native" "${thps4_build_source}/src"
    "${NATIVE}" "${GAME}" "${SDK}/runtime" "${thps4_build_source}" "${CMAKE_CURRENT_BINARY_DIR}" "${glslang_SOURCE_DIR}")
target_include_directories(thps4_host SYSTEM PRIVATE "${imgui_SOURCE_DIR}")
target_compile_options(thps4_host PRIVATE -include "${NATIVE}/compat/crt.h"
    -fno-strict-aliasing -fsigned-char)
target_compile_definitions(thps4_host PRIVATE MULTIGAME_THPS4 XBE_VERBOSE_LOG)
set_source_files_properties("${thps4_build_source}/native/vk_shader.cpp" PROPERTIES COMPILE_DEFINITIONS ENABLE_HLSL)
target_link_libraries(thps4_host PRIVATE SDL3::SDL3 tomlplusplus::tomlplusplus
    glslang glslang-default-resource-limits vulkan android log mediandk z dl)
target_link_options(thps4_host PRIVATE -Wl,-z,max-page-size=16384 -Wl,-z,global)

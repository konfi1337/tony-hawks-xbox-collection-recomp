set(thps3_sources ${RUNTIME_SOURCES})
list(FILTER thps3_sources EXCLUDE REGEX "/runtime/xdk/")
add_library(thps3_host SHARED ${thps3_sources}
    ${NATIVE}/xbox_image.cpp ${REPO}/tools/thps3-headless.cpp
    ${SDK}/harness/app_headless.cpp ${SDK}/harness/null_audio.cpp
    ${SDK}/harness/null_backend.cpp ${SDK}/harness/pad_script.cpp
    ${SDK}/harness/reference_renderer.cpp)
target_include_directories(thps3_host PRIVATE ${NATIVE}/compat ${SDK}/harness/compat
    ${SDK}/harness ${NATIVE} ${GAME} ${SDK}/runtime)
target_compile_definitions(thps3_host PRIVATE XBE_RAW_VERTICES=0 XBE_RENDER_THREAD=0)
target_compile_options(thps3_host PRIVATE -fno-strict-aliasing -fsigned-char)
target_link_libraries(thps3_host PRIVATE android log dl EGL GLESv3)
target_link_options(thps3_host PRIVATE -Wl,-z,max-page-size=16384 -Wl,-z,global)

# Use the collection's actual panel and layout editor on the Android overlay.
target_sources(thps3_host PRIVATE
    ${GAME}/common/menu.cpp ${NATIVE}/touch.cpp ${NATIVE}/control_transfer.cpp
    ${REPO}/tools/thps3-ui.cpp
    ${imgui_SOURCE_DIR}/imgui.cpp ${imgui_SOURCE_DIR}/imgui_draw.cpp
    ${imgui_SOURCE_DIR}/imgui_tables.cpp ${imgui_SOURCE_DIR}/imgui_widgets.cpp
    ${imgui_SOURCE_DIR}/backends/imgui_impl_opengl3.cpp)
target_include_directories(thps3_host PRIVATE ${imgui_SOURCE_DIR} ${REPO}/tools)
target_compile_definitions(thps3_host PRIVATE MULTIGAME_THPS3 IMGUI_IMPL_OPENGL_ES3)
target_link_libraries(thps3_host PRIVATE SDL3::SDL3)

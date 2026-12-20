cmake_minimum_required(VERSION 3.22.1)

Project(Winlator)

set(CMAKE_C_FLAGS "${CMAKE_C_FLAGS} -O2 -Wno-unused-function -Wimplicit-function-declaration")

# ── DIS frame generator ──
# The generator lives in ../dis. Shaders are compiled to SPIR-V and embedded as C arrays;
# nothing is shipped as an asset.
set(DIS_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../dis)
set(DIS_SHADER_DIR ${DIS_DIR}/shaders)
set(DIS_SHADER_OUT_DIR ${CMAKE_CURRENT_BINARY_DIR}/dis_gen/shaders)
file(MAKE_DIRECTORY ${DIS_SHADER_OUT_DIR})

if(NOT ANDROID_NDK)
    set(ANDROID_NDK ${CMAKE_ANDROID_NDK})
endif()

if(CMAKE_HOST_WIN32)
    set(GLSLC_EXECUTABLE "${ANDROID_NDK}/shader-tools/windows-x86_64/glslc.exe")
elseif(CMAKE_HOST_SYSTEM_NAME STREQUAL "Darwin")
    set(GLSLC_EXECUTABLE "${ANDROID_NDK}/shader-tools/darwin-x86_64/glslc")
else()
    set(GLSLC_EXECUTABLE "${ANDROID_NDK}/shader-tools/linux-x86_64/glslc")
endif()

if(NOT EXISTS "${GLSLC_EXECUTABLE}")
    message(FATAL_ERROR "glslc not found at ${GLSLC_EXECUTABLE}. Check NDK installation.")
endif()

set(DIS_SHADERS
        dis_downscale_rgba8
        dis_downscale_r32
        dis_luma_r32
        dis_gradient
        dis_inverse_search
        dis_propagate
        dis_densify
        dis_flow_to_ahb
        dis_interpolate
        dis_vr_prep
        dis_vr_d1
        dis_vr_d2
        dis_vr_w
        dis_vr_coef
        dis_vr_sor
        dis_vr_add
        dis_debug_copy
)

set(DIS_SHADER_HEADERS)
foreach(SHADER ${DIS_SHADERS})
    set(VAR ${SHADER}_comp)
    set(SRC ${DIS_SHADER_DIR}/${SHADER}.comp)
    set(SPV ${DIS_SHADER_OUT_DIR}/${VAR}.spv)
    set(HDR ${DIS_SHADER_OUT_DIR}/${VAR}.spv.h)
    add_custom_command(
            OUTPUT ${HDR}
            COMMAND ${GLSLC_EXECUTABLE} --target-env=vulkan1.1 -O ${SRC} -o ${SPV}
            COMMAND ${CMAKE_COMMAND} -DINPUT_FILE=${SPV} -DOUTPUT_FILE=${HDR} -DVAR_NAME=${VAR}
            -P ${DIS_DIR}/bin2c.cmake
            DEPENDS ${SRC} ${DIS_DIR}/bin2c.cmake
            COMMENT "Compiling DIS shader ${SHADER}.comp"
            VERBATIM
    )
    list(APPEND DIS_SHADER_HEADERS ${HDR})
endforeach()
add_custom_target(dis_shaders DEPENDS ${DIS_SHADER_HEADERS})

include_directories(include
                    ${DIS_DIR}
                    ${CMAKE_CURRENT_SOURCE_DIR}/../qcom
                    ${CMAKE_CURRENT_BINARY_DIR}/dis_gen)

add_library(winlator SHARED
            src/drawable.c
            src/gpu_image.c
            src/gpu_helper.c
            src/sysvshared_memory.c
            src/xconnector_epoll.c
            src/xinput_stream.c
            src/xoutput_stream.c
            src/arrays.c
            src/ring_buffer.c
            src/rambooster.c
            src/wine_registry_editor.c
            src/cpu_affinity_jni.cpp
            src/scanout_context.cpp
            src/directscanout_jni.cpp
            src/scanout_buffer_jni.cpp
            ../dis/dis.cpp
            ../dis/dis_jni.cpp
            ../qcom/qcom.cpp
            ../xr/engine.c
            ../xr/framebuffer.c
            ../xr/input.c
            ../xr/main.c
            ../xr/math.c
            ../xr/renderer.c
            framegen_service.cpp
            framegen_jni.cpp)

add_dependencies(winlator dis_shaders)

set_target_properties(winlator PROPERTIES
                      CXX_STANDARD 17
                      CXX_STANDARD_REQUIRED ON)

target_compile_definitions(winlator PRIVATE VK_USE_PLATFORM_ANDROID_KHR)

target_link_libraries(winlator
                      log
                      android
                      jnigraphics
                      openxr_loader
                      EGL
                      GLESv2
                      GLESv3
                      vulkan)

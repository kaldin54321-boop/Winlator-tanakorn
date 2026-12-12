#ifndef VORTEK_SHADER_INSPECTOR_H
#define VORTEK_SHADER_INSPECTOR_H

#include <pthread.h>

#include "vortek.h"
#include "vulkan_wrapper.h"

typedef struct ShaderModule {
    VkShaderModule module;
    uint32_t* code;
    size_t codeSize;
} ShaderModule;

typedef struct ShaderInspector {
    VulkanWrapper* wrapper;
    bool checkClipDistance;       /* workaround for vertex explosion on Mali devices */
    bool convertFormatScaled;     /* workaround for t-pose issue on D3D9 games */
    bool removeImageBoundCheck;   /* workaround for black screen on Mali devices */
    bool removePointSizeExport;   /* workaround for graphical glitches on DXVK > 2.3.1 */
    bool checkInOutVariablesSize; /* workaround for freeze issues on DXVK > 2.3.1 */

    // Pipeline creation runs on the async workers, and DXVK routinely shares one
    // shader module across several pipelines. inspectShaderStages() converts the
    // wrapper on first use (creates the driver module, frees the SPIR-V copy),
    // so two workers reaching the same module at once would race on
    // module->module/code. Only the inspection is serialized; the driver-side
    // compiles still run in parallel, which is where the time goes.
    pthread_mutex_t mutex;
} ShaderInspector;

extern ShaderInspector* ShaderInspector_create(VkContext* context, VkPhysicalDevice physicalDevice, VkPhysicalDeviceFeatures* supportedFeatures);
extern VkResult ShaderInspector_inspectShaderStages(ShaderInspector* shaderInspector, VkDevice device, VkPipelineShaderStageCreateInfo* stageInfos, uint32_t stageCount, const VkPipelineVertexInputStateCreateInfo* vertexInputState);
extern VkResult ShaderInspector_createModule(ShaderInspector* shaderInspector, VkDevice device, const uint32_t* code, size_t codeSize, ShaderModule** ppModule);
extern bool isFormatScaled(VkFormat format);

#endif
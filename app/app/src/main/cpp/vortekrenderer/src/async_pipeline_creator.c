#include "async_pipeline_creator.h"
#include "vortek_serializer.h"
#include "vulkan_helper.h"

// Guards the deserialize-into-heap-array step against an absurd client count.
#define MAX_PIPELINE_CREATE_COUNT (1 << 20)

typedef struct PipelineCreateRequest {
    VkContext* context;
    VkDevice device;
    VkPipelineCache pipelineCache;
    PipelineType type;
    uint32_t pipelineCount;
    void* pipelineInfos;
    ShaderInspector* shaderInspector;
    MemoryPool memoryPool;
    int notifyFd;
    VulkanWrapper* wrapper;
} PipelineCreateRequest;

static void pipelineCreateThread(void* param) {
    PipelineCreateRequest* pipelineCreateRequest = param;
    VkContext* context = pipelineCreateRequest->context;
    VkResult result = VK_SUCCESS;

    // pipelineCount comes straight off the wire; keep these off the worker stack.
    uint32_t pipelineCount = pipelineCreateRequest->pipelineCount;
    size_t bufferSize = sizeof(VkResult) + (size_t)pipelineCount * VK_HANDLE_BYTE_COUNT;
    VkPipeline* pipelines = pipelineCount > 0 ? calloc(pipelineCount, sizeof(VkPipeline)) : NULL;
    char* outputBuffer = malloc(bufferSize);

    if (outputBuffer && (!pipelineCount || pipelines)) {
        if (pipelineCreateRequest->type == PIPELINE_TYPE_GRAPHICS) {
            VkGraphicsPipelineCreateInfo* createInfos = pipelineCreateRequest->pipelineInfos;

            for (int i = 0; i < pipelineCount; i++) {
                ShaderInspector_inspectShaderStages(pipelineCreateRequest->shaderInspector, pipelineCreateRequest->device, (VkPipelineShaderStageCreateInfo*)createInfos[i].pStages, createInfos[i].stageCount, createInfos[i].pVertexInputState);
            }

            result = pipelineCreateRequest->wrapper->vkCreateGraphicsPipelines(pipelineCreateRequest->device, pipelineCreateRequest->pipelineCache, pipelineCount, createInfos, NULL, pipelines);
        }
        else if (pipelineCreateRequest->type == PIPELINE_TYPE_COMPUTE) {
            VkComputePipelineCreateInfo* createInfos = pipelineCreateRequest->pipelineInfos;

            for (int i = 0; i < pipelineCount; i++) {
                ShaderInspector_inspectShaderStages(pipelineCreateRequest->shaderInspector, pipelineCreateRequest->device, (VkPipelineShaderStageCreateInfo*)&createInfos[i].stage, 1, NULL);
            }

            result = pipelineCreateRequest->wrapper->vkCreateComputePipelines(pipelineCreateRequest->device, pipelineCreateRequest->pipelineCache, pipelineCount, createInfos, NULL, pipelines);
        }
    }
    else result = VK_ERROR_OUT_OF_HOST_MEMORY;

    vt_free(&pipelineCreateRequest->memoryPool);

    if (outputBuffer) {
        memset(outputBuffer, 0, bufferSize);
        *(int*)(outputBuffer + 0) = result;
        for (int i = 0, j = sizeof(VkResult); pipelines && i < pipelineCount; i++, j += VK_HANDLE_BYTE_COUNT) {
            *(uint64_t*)(outputBuffer + j) = (uint64_t)pipelines[i];
        }

        write(pipelineCreateRequest->notifyFd, outputBuffer, bufferSize);
        MEMFREE(outputBuffer);
    }

    MEMFREE(pipelines);
    CLOSEFD(pipelineCreateRequest->notifyFd);
    MEMFREE(pipelineCreateRequest->pipelineInfos);
    MEMFREE(pipelineCreateRequest);

    // Balanced with asyncPipelineJobQueued() below. Wakes DestroyDevice /
    // context teardown, which must not free the device or a shader-module
    // wrapper this job was still using.
    if (context) asyncPipelineJobFinished(context);
}

void AsyncPipelineCreator_create(VkContext* context, PipelineType type) {
    PipelineCreateRequest* pipelineCreateRequest = calloc(1, sizeof(PipelineCreateRequest));
    pipelineCreateRequest->context = context;
    pipelineCreateRequest->type = type;
    pipelineCreateRequest->shaderInspector = context->shaderInspector;
    pipelineCreateRequest->wrapper = context->wrapper;

    uint64_t deviceId = 0;
    uint64_t pipelineCacheId = 0;

    bool success = true;

    if (type == PIPELINE_TYPE_GRAPHICS) {
        vt_unserialize_vkCreateGraphicsPipelines((VkDevice)&deviceId, (VkPipelineCache)&pipelineCacheId, &pipelineCreateRequest->pipelineCount, NULL, NULL, NULL, context->inputBuffer, NULL);

        VkGraphicsPipelineCreateInfo* createInfos = pipelineCreateRequest->pipelineCount > 0 && pipelineCreateRequest->pipelineCount <= MAX_PIPELINE_CREATE_COUNT
                                                    ? calloc(pipelineCreateRequest->pipelineCount, sizeof(VkGraphicsPipelineCreateInfo)) : NULL;
        if (pipelineCreateRequest->pipelineCount > 0 && !createInfos) success = false;
        else {
            vt_unserialize_vkCreateGraphicsPipelines(VK_NULL_HANDLE, VK_NULL_HANDLE, NULL, createInfos, NULL, NULL, context->inputBuffer, &pipelineCreateRequest->memoryPool);
            pipelineCreateRequest->pipelineInfos = createInfos;
        }
    }
    else if (type == PIPELINE_TYPE_COMPUTE) {
        vt_unserialize_vkCreateComputePipelines((VkDevice)&deviceId, (VkPipelineCache)&pipelineCacheId, &pipelineCreateRequest->pipelineCount, NULL, NULL, NULL, context->inputBuffer, NULL);

        VkComputePipelineCreateInfo* createInfos = pipelineCreateRequest->pipelineCount > 0 && pipelineCreateRequest->pipelineCount <= MAX_PIPELINE_CREATE_COUNT
                                                    ? calloc(pipelineCreateRequest->pipelineCount, sizeof(VkComputePipelineCreateInfo)) : NULL;
        if (pipelineCreateRequest->pipelineCount > 0 && !createInfos) success = false;
        else {
            vt_unserialize_vkCreateComputePipelines(VK_NULL_HANDLE, VK_NULL_HANDLE, NULL, createInfos, NULL, NULL, context->inputBuffer, &pipelineCreateRequest->memoryPool);
            pipelineCreateRequest->pipelineInfos = createInfos;
        }
    }

    pipelineCreateRequest->device = VkObject_fromId(deviceId);
    pipelineCreateRequest->pipelineCache = VkObject_fromId(pipelineCacheId);

    int fds[2] = {0};
    char pipeSuccess = (pipe(fds) == 0 && success) ? 1 : 0;
    send_fds(context->clientFd, fds, pipeSuccess ? 1 : 0, &pipeSuccess, 1);

    if (pipeSuccess) {
        pipelineCreateRequest->notifyFd = fds[1];
        CLOSEFD(fds[0]);
        // Count the job before it can start; the worker decrements it on every
        // exit path, including when the client is already gone and the result
        // write fails.
        asyncPipelineJobQueued(context);
        ThreadPool_run(context->threadPool, pipelineCreateThread, pipelineCreateRequest);
    }
    else {
        if (fds[0] > 0) CLOSEFD(fds[0]);
        if (fds[1] > 0) CLOSEFD(fds[1]);
        vt_free(&pipelineCreateRequest->memoryPool);
        MEMFREE(pipelineCreateRequest->pipelineInfos);
        MEMFREE(pipelineCreateRequest);
    }
}
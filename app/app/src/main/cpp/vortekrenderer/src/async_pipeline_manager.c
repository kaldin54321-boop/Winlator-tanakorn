#include "async_pipeline_manager.h"
#include "vortek_serializer.h"
#include "vulkan_helper.h"

typedef struct CreateGraphicsPipelinesRequest {
    VkContext* context;
    RingBuffer* responseRing;
    VkDevice device;
    VkPipelineCache pipelineCache;
    uint32_t pipelineCount;
    VkGraphicsPipelineCreateInfo* createInfos;
    MemoryPool memoryPool;
    ArraySet busyObjects;
} CreateGraphicsPipelinesRequest;

typedef struct CreateComputePipelinesRequest {
    VkContext* context;
    RingBuffer* responseRing;
    VkDevice device;
    VkPipelineCache pipelineCache;
    uint32_t pipelineCount;
    VkComputePipelineCreateInfo* createInfos;
    MemoryPool memoryPool;
} CreateComputePipelinesRequest;

typedef struct BusyObject {
    VkObjectType type;
    VkDevice device;
    uint32_t usedCount;
    bool destroyed;
} BusyObject;

#define ASYNC_CREATION_MIN_CODE_SIZE 25000

// Guards the deserialize-into-heap-array step against an absurd client count.
#define MAX_PIPELINE_CREATE_COUNT (1 << 20)

static uint64_t maxPendingPipelineId = 0xFFFFFFFFFFFF;

static void markVkObjectAsUnused(AsyncPipelineManager* manager, void* handle) {
    if (!handle) return;
    pthread_mutex_lock(&manager->pendingPipelinesMutex);
    BusyObject* busyObject = SparseArray64_get(&manager->busyObjects, (uint64_t)handle);
    if (busyObject && busyObject->usedCount > 0) busyObject->usedCount--;
    pthread_mutex_unlock(&manager->pendingPipelinesMutex);
}

static void markVkObjectAsBusy(AsyncPipelineManager* manager, VkObjectType type, VkDevice device, void* handle) {
    if (!handle) return;
    pthread_mutex_lock(&manager->pendingPipelinesMutex);
    const uint64_t key = (uint64_t)handle;
    BusyObject* busyObject = SparseArray64_get(&manager->busyObjects, key);
    if (!busyObject) {
        busyObject = calloc(1, sizeof(BusyObject));
        busyObject->type = type;
        busyObject->device = device;
        SparseArray64_put(&manager->busyObjects, key, busyObject);
    }
    busyObject->usedCount++;
    pthread_mutex_unlock(&manager->pendingPipelinesMutex);
}

static void destroyUnusedVkObjects(AsyncPipelineManager* manager) {
    for (int i = manager->busyObjects.size-1; i >= 0; i--) {
        BusyObject* busyObject = manager->busyObjects.entries[i].value;
        if (busyObject->destroyed && busyObject->usedCount == 0) {
            void* handle = (void*)manager->busyObjects.entries[i].key;
            destroyVkObject(manager->wrapper, busyObject->type, busyObject->device, handle);
            free(busyObject);
            SparseArray64_removeAt(&manager->busyObjects, i);
        }
    }
}


// DXVK 2.5+/3.x use VK_KHR_maintenance5 pipeline shader code: the stage's
// VkShaderModuleCreateInfo sits in pNext and stage.module is VK_NULL_HANDLE.
// Convert it into a temporary Vortek ShaderModule wrapper so the usual
// ShaderInspector workarounds (BC handling, point-size export removal,
// vertex format fixes, etc.) still run before the host pipeline is created.
static VkShaderModuleCreateInfo* detachInlineShaderModuleCreateInfo(VkPipelineShaderStageCreateInfo* stageInfo) {
    VkBaseOutStructure* prev = NULL;
    VkBaseOutStructure* cur = (VkBaseOutStructure*)stageInfo->pNext;
    while (cur) {
        if (cur->sType == VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO) {
            if (prev) prev->pNext = cur->pNext;
            else stageInfo->pNext = (void*)cur->pNext;
            cur->pNext = NULL;
            return (VkShaderModuleCreateInfo*)cur;
        }
        prev = cur;
        cur = cur->pNext;
    }
    return NULL;
}

static void prepareInlineShaderStages(VkContext* context, VkDevice device,
        VkPipelineShaderStageCreateInfo* stages, uint32_t stageCount,
        ArrayList* inlineModules) {
    for (uint32_t i = 0; i < stageCount; i++) {
        VkPipelineShaderStageCreateInfo* stageInfo = &stages[i];
        if (stageInfo->module != VK_NULL_HANDLE) continue;
        VkShaderModuleCreateInfo* createInfo = detachInlineShaderModuleCreateInfo(stageInfo);
        if (!createInfo || !createInfo->pCode || createInfo->codeSize < 4) continue;
        ShaderModule* wrapper = NULL;
        if (ShaderInspector_createModule(context->shaderInspector, device,
                createInfo->pCode, createInfo->codeSize, &wrapper) == VK_SUCCESS && wrapper) {
            stageInfo->module = (VkShaderModule)wrapper;
            ArrayList_add(inlineModules, wrapper);
        }
        else {
            createInfo->pNext = (void*)stageInfo->pNext;
            stageInfo->pNext = createInfo;
        }
    }
}

static void cleanupInlineShaderStages(VkContext* context, VkDevice device, ArrayList* inlineModules) {
    for (int i = 0; i < inlineModules->size; i++) {
        ShaderModule* wrapper = inlineModules->elements[i];
        if (!wrapper) continue;
        if (wrapper->module != VK_NULL_HANDLE)
            context->wrapper->vkDestroyShaderModule(device, wrapper->module, NULL);
        MEMFREE(wrapper->code);
        free(wrapper);
    }
    ArrayList_free(inlineModules, false);
}

static void createGraphicsPipelinesThread(void* param) {
    CreateGraphicsPipelinesRequest* req = param;
    VkContext* context = req->context;
    AsyncPipelineManager* manager = &context->asyncPipelineManager;
    ShaderInspector* shaderInspector = context->shaderInspector;

    // pipelineCount comes straight off the wire; keep these off the worker stack.
    uint32_t pipelineCount = req->pipelineCount;
    size_t bufferSize = sizeof(VkResult) + (size_t)pipelineCount * VK_HANDLE_BYTE_COUNT;
    VkPipeline* pipelines = pipelineCount > 0 ? calloc(pipelineCount, sizeof(VkPipeline)) : NULL;
    char* outputBuffer = malloc(bufferSize);
    bool asyncCreation = req->busyObjects.size > 0;
    uint64_t* pendingPipelineIds = (asyncCreation && pipelineCount > 0) ? calloc(pipelineCount, sizeof(uint64_t)) : NULL;

    if (outputBuffer && (!pipelineCount || pipelines) && (!asyncCreation || pendingPipelineIds)) {
        VkResult result = VK_SUCCESS;
        ArrayList inlineModules = {0};

        for (int i = 0, j; i < pipelineCount; i++) {
            prepareInlineShaderStages(context, req->device, (VkPipelineShaderStageCreateInfo*)req->createInfos[i].pStages, req->createInfos[i].stageCount, &inlineModules);
            ShaderInspector_inspectShaderStages(shaderInspector, req->device, (VkPipelineShaderStageCreateInfo*)req->createInfos[i].pStages, req->createInfos[i].stageCount, req->createInfos[i].pVertexInputState);
        }

        if (asyncCreation) {
            *(int*)(outputBuffer + 0) = VK_NOT_READY;
            for (int i = 0, j = sizeof(VkResult); i < pipelineCount; i++, j += VK_HANDLE_BYTE_COUNT) {
                pthread_mutex_lock(&manager->pendingPipelinesMutex);
                pendingPipelineIds[i] = maxPendingPipelineId++;
                SparseArray64_put(&manager->pendingPipelines, pendingPipelineIds[i], NULL);
                pthread_mutex_unlock(&manager->pendingPipelinesMutex);
                *(uint64_t*)(outputBuffer + j) = pendingPipelineIds[i];
            }
            RingBuffer_write(req->responseRing, outputBuffer, bufferSize);
        }

        result = context->wrapper->vkCreateGraphicsPipelines(req->device, req->pipelineCache, pipelineCount, req->createInfos, NULL, pipelines);
        cleanupInlineShaderStages(context, req->device, &inlineModules);

        if (asyncCreation) {
            for (int i = 0; i < req->busyObjects.size; i++) markVkObjectAsUnused(manager, req->busyObjects.values[i]);
            ArraySet_free(&req->busyObjects, false);

            for (int i = 0; i < pipelineCount; i++) {
                pthread_mutex_lock(&manager->pendingPipelinesMutex);
                SparseArray64_put(&manager->pendingPipelines, pendingPipelineIds[i], pipelines[i]);
                pthread_mutex_unlock(&manager->pendingPipelinesMutex);
            }
        }
        else {
            *(int*)(outputBuffer + 0) = result;
            for (int i = 0, j = sizeof(VkResult); i < pipelineCount; i++, j += VK_HANDLE_BYTE_COUNT) {
                *(uint64_t*)(outputBuffer + j) = (uint64_t)pipelines[i];
            }
            RingBuffer_write(req->responseRing, outputBuffer, bufferSize);
        }
    }
    else {
        if (asyncCreation) {
            for (int i = 0; i < req->busyObjects.size; i++) markVkObjectAsUnused(manager, req->busyObjects.values[i]);
            ArraySet_free(&req->busyObjects, false);
        }
        if (outputBuffer) {
            memset(outputBuffer, 0, bufferSize);
            *(int*)(outputBuffer + 0) = VK_ERROR_OUT_OF_HOST_MEMORY;
            RingBuffer_write(req->responseRing, outputBuffer, bufferSize);
        }
    }

    mp_free(&req->memoryPool);
    MEMFREE(pipelines);
    MEMFREE(outputBuffer);
    MEMFREE(pendingPipelineIds);
    free(req);

    // Balanced with asyncPipelineJobQueued() in the create entry points. Wakes
    // DestroyDevice / context teardown, which must not free the device or a
    // shader-module wrapper this job was still using.
    if (context) asyncPipelineJobFinished(context);
}

static void createComputePipelinesThread(void* param) {
    CreateComputePipelinesRequest* req = param;
    VkContext* context = req->context;
    ShaderInspector* shaderInspector = context->shaderInspector;

    // pipelineCount comes straight off the wire; keep these off the worker stack.
    uint32_t pipelineCount = req->pipelineCount;
    size_t bufferSize = sizeof(VkResult) + (size_t)pipelineCount * VK_HANDLE_BYTE_COUNT;
    VkPipeline* pipelines = pipelineCount > 0 ? calloc(pipelineCount, sizeof(VkPipeline)) : NULL;
    char* outputBuffer = malloc(bufferSize);
    VkResult result = VK_SUCCESS;

    if (outputBuffer && (!pipelineCount || pipelines)) {
        ArrayList inlineModules = {0};
        for (int i = 0; i < pipelineCount; i++) {
            prepareInlineShaderStages(context, req->device, (VkPipelineShaderStageCreateInfo*)&req->createInfos[i].stage, 1, &inlineModules);
            ShaderInspector_inspectShaderStages(shaderInspector, req->device, (VkPipelineShaderStageCreateInfo*)&req->createInfos[i].stage, 1, NULL);
        }
        result = context->wrapper->vkCreateComputePipelines(req->device, req->pipelineCache, pipelineCount, req->createInfos, NULL, pipelines);
        cleanupInlineShaderStages(context, req->device, &inlineModules);

        memset(outputBuffer, 0, bufferSize);
        *(int*)(outputBuffer + 0) = result;
        for (int i = 0, j = sizeof(VkResult); pipelines && i < pipelineCount; i++, j += VK_HANDLE_BYTE_COUNT) {
            *(uint64_t*)(outputBuffer + j) = (uint64_t)pipelines[i];
        }
    }
    else if (outputBuffer) {
        memset(outputBuffer, 0, bufferSize);
        *(int*)(outputBuffer + 0) = VK_ERROR_OUT_OF_HOST_MEMORY;
    }

    mp_free(&req->memoryPool);

    if (outputBuffer) RingBuffer_write(req->responseRing, outputBuffer, bufferSize);

    MEMFREE(pipelines);
    MEMFREE(outputBuffer);
    free(req);

    // Balanced with asyncPipelineJobQueued() in the create entry points.
    if (context) asyncPipelineJobFinished(context);
}

void AsyncPipelineManager_createGraphicsPipelines(VkContext* context) {
    ringid_t ringId = *(ringid_t*)(context->inputBuffer + 0);
    CreateGraphicsPipelinesRequest* createPipelinesRequest = calloc(1, sizeof(CreateGraphicsPipelinesRequest));
    createPipelinesRequest->context = context;
    createPipelinesRequest->responseRing = context->ringPool[ringId].ring;

    char* inputBuffer = context->inputBuffer + sizeof(ringid_t);

    uint64_t deviceId = 0;
    uint64_t pipelineCacheId = 0;

    vt_unserialize_vkCreateGraphicsPipelines((VkDevice)&deviceId, (VkPipelineCache)&pipelineCacheId, &createPipelinesRequest->pipelineCount, NULL, NULL, NULL, inputBuffer, NULL);

    // pipelineCount comes straight off the wire; refuse absurd values instead
    // of deserializing into a multi-gigabyte allocation. The guest is already
    // unreachable at that point (it sized its own response buffer from the same
    // count), so dropping the request keeps the host alive where it matters.
    if (createPipelinesRequest->pipelineCount > MAX_PIPELINE_CREATE_COUNT) {
        mp_free(&createPipelinesRequest->memoryPool);
        free(createPipelinesRequest);
        return;
    }

    VkGraphicsPipelineCreateInfo* createInfos = mp_alloc(&createPipelinesRequest->memoryPool, createPipelinesRequest->pipelineCount * sizeof(VkGraphicsPipelineCreateInfo));
    vt_unserialize_vkCreateGraphicsPipelines(VK_NULL_HANDLE, VK_NULL_HANDLE, NULL, createInfos, NULL, NULL, inputBuffer, &createPipelinesRequest->memoryPool);
    createPipelinesRequest->createInfos = createInfos;
    createPipelinesRequest->device = VkObject_fromId(deviceId);
    createPipelinesRequest->pipelineCache = VkObject_fromId(pipelineCacheId);

    bool asyncCreation = false;
    if (context->asyncPipelineCreation) {
        for (int i = 0, j; i < createPipelinesRequest->pipelineCount && !asyncCreation; i++) {
            for (j = 0; j < createInfos[i].stageCount; j++) {
                VkPipelineShaderStageCreateInfo* stageInfo = (VkPipelineShaderStageCreateInfo*)&createInfos[i].pStages[j];
                if (stageInfo->module && ((ShaderModule*)stageInfo->module)->codeSize >= ASYNC_CREATION_MIN_CODE_SIZE) {
                    asyncCreation = true;
                    break;
                }
            }
        }
    }

    if (asyncCreation) {
        for (int i = 0, j; i < createPipelinesRequest->pipelineCount; i++) {
            for (j = 0; j < createInfos[i].stageCount; j++) {
                VkPipelineShaderStageCreateInfo* stageInfo = (VkPipelineShaderStageCreateInfo*)&createInfos[i].pStages[j];
                if (stageInfo->module) {
                    markVkObjectAsBusy(&context->asyncPipelineManager, VK_OBJECT_TYPE_SHADER_MODULE, createPipelinesRequest->device, stageInfo->module);
                    ArraySet_put(&createPipelinesRequest->busyObjects, stageInfo->module);
                }
            }
        }
    }

    // Count the job before it can start; the worker decrements it on every exit
    // path. DestroyDevice/context teardown wait on this counter.
    asyncPipelineJobQueued(context);
    ThreadPool_run(context->threadPool, createGraphicsPipelinesThread, createPipelinesRequest);
}

void AsyncPipelineManager_createComputePipelines(VkContext* context) {
    ringid_t ringId = *(ringid_t*)(context->inputBuffer + 0);
    CreateComputePipelinesRequest* createPipelinesRequest = calloc(1, sizeof(CreateComputePipelinesRequest));
    createPipelinesRequest->context = context;
    createPipelinesRequest->responseRing = context->ringPool[ringId].ring;

    char* inputBuffer = context->inputBuffer + sizeof(ringid_t);

    uint64_t deviceId = 0;
    uint64_t pipelineCacheId = 0;

    vt_unserialize_vkCreateComputePipelines((VkDevice)&deviceId, (VkPipelineCache)&pipelineCacheId, &createPipelinesRequest->pipelineCount, NULL, NULL, NULL, inputBuffer, NULL);

    // See the graphics path: refuse absurd wire counts instead of allocating
    // a multi-gigabyte create-info array for them.
    if (createPipelinesRequest->pipelineCount > MAX_PIPELINE_CREATE_COUNT) {
        mp_free(&createPipelinesRequest->memoryPool);
        free(createPipelinesRequest);
        return;
    }

    VkComputePipelineCreateInfo* createInfos = mp_alloc(&createPipelinesRequest->memoryPool, createPipelinesRequest->pipelineCount * sizeof(VkComputePipelineCreateInfo));
    vt_unserialize_vkCreateComputePipelines(VK_NULL_HANDLE, VK_NULL_HANDLE, NULL, createInfos, NULL, NULL, inputBuffer, &createPipelinesRequest->memoryPool);
    createPipelinesRequest->createInfos = createInfos;
    createPipelinesRequest->device = VkObject_fromId(deviceId);
    createPipelinesRequest->pipelineCache = VkObject_fromId(pipelineCacheId);

    asyncPipelineJobQueued(context);
    ThreadPool_run(context->threadPool, createComputePipelinesThread, createPipelinesRequest);
}

VkPipeline AsyncPipelineManager_getHandle(AsyncPipelineManager* manager, uint64_t pipelineId) {
    VkPipeline pipeline;
    pthread_mutex_lock(&manager->pendingPipelinesMutex);

    if (SparseArray64_indexOfKey(&manager->pendingPipelines, pipelineId) < 0) {
        pipeline = VkObject_fromId(pipelineId);
        goto unlock;
    }

    pipeline = SparseArray64_get(&manager->pendingPipelines, pipelineId);
    if (pipeline) {
        destroyUnusedVkObjects(manager);
        SparseArray64_remove(&manager->pendingPipelines, pipelineId);
    }

unlock:
    pthread_mutex_unlock(&manager->pendingPipelinesMutex);
    return pipeline;
}

bool AsyncPipelineManager_markVkObjectAsDestroyed(AsyncPipelineManager* manager, void* handle) {
    if (!handle || manager->busyObjects.size == 0) return false;
    pthread_mutex_lock(&manager->pendingPipelinesMutex);
    BusyObject* busyObject = SparseArray64_get(&manager->busyObjects, (uint64_t)handle);
    bool marked = false;
    if (busyObject && busyObject->usedCount > 0) {
        busyObject->destroyed = true;
        marked = true;
    }
    pthread_mutex_unlock(&manager->pendingPipelinesMutex);
    return marked;
}

void AsyncPipelineManager_destroy(AsyncPipelineManager* manager) {
    destroyUnusedVkObjects(manager);
    SparseArray64_free(&manager->pendingPipelines, true);
    pthread_mutex_destroy(&manager->pendingPipelinesMutex);
}
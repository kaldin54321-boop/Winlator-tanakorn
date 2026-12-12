#ifndef VORTEK_CONTEXT_H
#define VORTEK_CONTEXT_H

#include "vortek.h"
#include "vulkan_wrapper.h"
#include "xwindow_swapchain.h"
#include "texture_decoder.h"
#include "async_pipeline_creator.h"
#include "timeline_semaphore.h"

typedef struct VkContext {
    VulkanWrapper* wrapper;
    int clientFd;
    int vkMaxVersion;
    short maxDeviceMemory;
    short imageCacheSize;
    ResourceMemoryType resourceMemoryType;
    bool lowTexMem;
    bool fristonerrWrapper;
    ArrayList* exposedDeviceExtensions;
    ArrayList* disabledDeviceExtensions;
    uint64_t totalAllocationSize;

    bool hasExternalMemoryFd;
    bool hasExternalMemoryDMABuf;

#if ENABLE_VALIDATION_LAYER
    VkDebugReportCallbackEXT debugReportCallback;
#endif

    char* inputBuffer;
    int inputBufferSize;
    MemoryPool memoryPool;

    pthread_t requestHandlerThread;
    RingBuffer* clientRing;
    RingBuffer* serverRing;
    VkResult status;

    int graphicsQueueIndex;

    TextureDecoder* textureDecoder;
    ShaderInspector* shaderInspector;
    ThreadPool* threadPool;

    ArrayList extraDataRequests;
    pthread_mutex_t extraDataRequestsMutex;

    JMethods jmethods;
    char* engineName;
    uint32_t engineVersion;
    VkDriverId driverID;

    // Async pipeline creation outlives the request that queued it: the client
    // releases its call mutex as soon as the result pipe is handed over and only
    // then blocks reading the result, so the guest is free to destroy the shader
    // modules named by the create-info, or the device itself, while the worker
    // is still inside ShaderInspector/vkCreatePipelines. Track the jobs here,
    // keep deferred shader-module wrappers alive until the last job finishes,
    // and make DestroyDevice/DestroyInstance wait for them.
    pthread_mutex_t asyncPipelineMutex;
    pthread_cond_t asyncPipelineCond;
    int pendingAsyncPipelines;
    ArrayList deferredShaderModules;
} VkContext;

typedef struct ExtraDataRequest {
    uint16_t requestId;
    void* data;
    int size;
} ExtraDataRequest;

extern VkContext* createVkContext(JNIEnv *env, jobject obj, int clientFd, jobject options);
extern void destroyVkContext(JNIEnv *env, VkContext* context);
extern bool handleExtraDataRequest(VkContext* context, uint16_t requestId, int requestLength);

// Async-pipeline lifetime guards. Queued/finished are called by the request
// handler thread around AsyncPipelineCreator_create()/the worker, the wait and
// defer helpers by the request handler or the context teardown thread.
extern void asyncPipelineJobQueued(VkContext* context);
extern void asyncPipelineJobFinished(VkContext* context);
extern void waitForPendingAsyncPipelines(VkContext* context);
extern void destroyOrDeferShaderModule(VkContext* context, VkDevice device, void* shaderModule);

#endif

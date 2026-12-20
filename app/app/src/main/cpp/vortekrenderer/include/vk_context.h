#ifndef VORTEK_CONTEXT_H
#define VORTEK_CONTEXT_H

#include "vortek.h"
#include "vulkan_wrapper.h"
#include "xwindow_swapchain.h"
#include "texture_decoder.h"
#include "async_pipeline_manager.h"
#include "synchronization_object_manager.h"

typedef struct VkContext {
    VulkanWrapper* wrapper;
    int clientFd;
    int vkMaxVersion;
    short maxDeviceMemory;
    short imageCacheSize;
    ResourceMemoryType resourceMemoryType;
    bool lowTexMem;
    bool fristonerrWrapper;
    // FristOneRR PanVK exports host-visible buffers through a CPU-cached
    // mapping that is not coherent with the GPU across cores; route AUTO
    // host-visible allocations through the coherent dma-heap path instead.
    bool forceCoherentHostMemory;
    ArrayList* exposedDeviceExtensions;
    ArrayList* disabledDeviceExtensions;
    uint64_t totalAllocationSize;
    uint8_t presentMode;
    uint16_t maxFramerate;
    bool asyncPipelineCreation;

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
    RingBufferPool ringPool[RING_POOL_ARRAY_LEN];
    VkResult status;

    int graphicsQueueIndex;

    TextureDecoder* textureDecoder;
    ShaderInspector* shaderInspector;
    ThreadPool* threadPool;

    ArrayList extraDataRequests;
    pthread_mutex_t extraDataRequestsMutex;

    JMethods jmethods;
    uint8_t engineID;
    uint32_t engineVersion;
    VkDriverId driverID;

    // Underlying host support for VK_EXT_transform_feedback. DXVK hard-requires
    // transformFeedback (+ geometryStreams) for every D3D10/11 feature level,
    // but many Android Vulkan 1.1 drivers (Qualcomm Adreno 610/612/613 stock,
    // Mali proprietary, ...) do not expose the extension. When the engine is
    // DXVK and the host cannot provide it, Vortek advertises an emulated copy
    // so DXVK can create the D3D11 device; transform-feedback commands are
    // dropped on the host side instead of calling NULL wrapper entrypoints.
    bool hostTransformFeedbackExtension;
    bool hostTransformFeedback;
    bool hostGeometryStreams;
    bool emulateTransformFeedback;

    AsyncPipelineManager asyncPipelineManager;

    // Async pipeline creation outlives the request that queued it: the client
    // releases its call mutex as soon as the result ring is handed over and only
    // then blocks reading the result, so the guest is free to destroy the shader
    // modules named by the create-info, or the device itself, while the worker
    // is still inside ShaderInspector/vkCreatePipelines. Track the jobs here,
    // keep deferred shader-module wrappers alive until the last job finishes,
    // and make DestroyDevice/DestroyInstance wait for them. (The manager's own
    // busy-object tracking covers the async-creation path; this counter also
    // covers synchronous-creation workers and the device handle itself.)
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
// handler thread around the async pipeline creation entry points / the worker,
// the wait and defer helpers by the request handler or the context teardown
// thread.
extern void asyncPipelineJobQueued(VkContext* context);
extern void asyncPipelineJobFinished(VkContext* context);
extern void waitForPendingAsyncPipelines(VkContext* context);
extern void destroyOrDeferShaderModule(VkContext* context, VkDevice device, void* shaderModule);

#endif

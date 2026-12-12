#include "xwindow_swapchain.h"
#include "vulkan_helper.h"

#include <string.h>

#define IMG_MIN(a, b) ((a) < (b) ? (a) : (b))

extern DeviceMemoryInfo deviceMemoryInfo;

static VkResult createImageMemory(VulkanWrapper* wrapper, VkDevice device, VkImage image, AHardwareBuffer* hardwareBuffer, VkDeviceMemory* pMemory);

void getWindowExtent(JMethods* jmethods, int windowId, VkExtent2D* extent) {
    extent->width = (*jmethods->env)->CallIntMethod(jmethods->env, jmethods->obj, jmethods->getWindowWidth, windowId);
    extent->height = (*jmethods->env)->CallIntMethod(jmethods->env, jmethods->obj, jmethods->getWindowHeight, windowId);
}

static AHardwareBuffer* getWindowHardwareBuffer(JMethods* jmethods, int windowId, jboolean useHALPixelFormatBGRA8888) {
    jlong hardwareBufferPtr = (*jmethods->env)->CallLongMethod(jmethods->env, jmethods->obj, jmethods->getWindowHardwareBuffer, windowId, useHALPixelFormatBGRA8888);
    return (AHardwareBuffer*)hardwareBufferPtr;
}

static VkResult createImageMemory(VulkanWrapper* wrapper, VkDevice device, VkImage image, AHardwareBuffer* hardwareBuffer, VkDeviceMemory* pMemory) {
    VkAndroidHardwareBufferPropertiesANDROID ahbProperties = {0};
    ahbProperties.sType = VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_PROPERTIES_ANDROID;
    VkResult result = wrapper->vkGetAndroidHardwareBufferPropertiesANDROID(device, hardwareBuffer, &ahbProperties);
    if (result != VK_SUCCESS) {
        println("vortek: swapchain AHB properties query failed result=%d", result);
        return result;
    }

    VkImportAndroidHardwareBufferInfoANDROID memoryImportInfo = {0};
    memoryImportInfo.sType = VK_STRUCTURE_TYPE_IMPORT_ANDROID_HARDWARE_BUFFER_INFO_ANDROID;
    memoryImportInfo.buffer = hardwareBuffer;

    VkMemoryDedicatedAllocateInfo memoryDedicatedInfo = {0};
    memoryDedicatedInfo.sType = VK_STRUCTURE_TYPE_MEMORY_DEDICATED_ALLOCATE_INFO;
    memoryDedicatedInfo.pNext = &memoryImportInfo;
    memoryDedicatedInfo.image = image;
    memoryDedicatedInfo.buffer = VK_NULL_HANDLE;

    VkMemoryAllocateInfo memoryInfo = {0};
    memoryInfo.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
    memoryInfo.pNext = &memoryDedicatedInfo;
    memoryInfo.allocationSize = ahbProperties.allocationSize;

    // Some imports (PanVK's gralloc path in particular) only accept certain
    // types from the reported bits, and strict drivers reject the rest with
    // VK_ERROR_INVALID_EXTERNAL_HANDLE instead of failing the properties
    // query. Try DEVICE_LOCAL first, then every other reported type.
    VkDeviceMemory memory = VK_NULL_HANDLE;
    uint32_t preferredType = getMemoryTypeIndex(ahbProperties.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
    uint32_t candidates[32];
    int candidateCount = 0;
    if (preferredType != MEMORY_TYPE_INDEX_INVALID && preferredType < 32)
        candidates[candidateCount++] = preferredType;
    for (uint32_t i = 0; i < 32; i++) {
        if (!(ahbProperties.memoryTypeBits & (1u << i))) continue;
        if (i == preferredType) continue;
        candidates[candidateCount++] = i;
    }
    if (candidateCount == 0) return VK_ERROR_INITIALIZATION_FAILED;

    result = VK_ERROR_INITIALIZATION_FAILED;
    for (int i = 0; i < candidateCount; i++) {
        memoryInfo.memoryTypeIndex = candidates[i];
        result = wrapper->vkAllocateMemory(device, &memoryInfo, NULL, &memory);
        if (result == VK_SUCCESS) break;
        println("vortek: swapchain AHB vkAllocateMemory type=%u failed result=%d",
                candidates[i], result);
    }
    if (result != VK_SUCCESS) {
        println("vortek: swapchain AHB import failed for all types bits=0x%x result=%d",
                ahbProperties.memoryTypeBits, result);
        return result;
    }

    result = wrapper->vkBindImageMemory(device, image, memory, 0);
    if (result != VK_SUCCESS) {
        println("vortek: swapchain AHB vkBindImageMemory failed result=%d", result);
        wrapper->vkFreeMemory(device, memory, NULL);
        return result;
    }

    *pMemory = memory;
    return VK_SUCCESS;
}

// Mesa PanVK builds that depend on the vendor gralloc mapper refuse to import
// an app-owned AHB when that mapper is unreachable (MTK), and their kbase
// dma-buf path cannot size gralloc fds that reject SEEK_END. Render into a
// driver-owned linear image instead and copy it into the window AHB when the
// guest presents.
static VkResult createCpuCopyImage(VkDevice device, XWindowSwapchain* swapchain, XWindowSwapchain_Image* swapchainImage, const VkImageCreateInfo* baseInfo) {
    VkImageCreateInfo imageInfo = *baseInfo;
    imageInfo.flags = 0;
    imageInfo.pNext = NULL;
    imageInfo.tiling = VK_IMAGE_TILING_LINEAR;
    imageInfo.usage |= VK_IMAGE_USAGE_TRANSFER_SRC_BIT;

    VkImage image = VK_NULL_HANDLE;
    VkResult result = swapchain->wrapper->vkCreateImage(device, &imageInfo, NULL, &image);
    if (result != VK_SUCCESS) {
        println("vortek: swapchain CPU-copy vkCreateImage failed result=%d", result);
        return result;
    }

    VkMemoryRequirements memReqs;
    swapchain->wrapper->vkGetImageMemoryRequirements(device, image, &memReqs);

    uint32_t memoryTypeIndex = MEMORY_TYPE_INDEX_INVALID;
    uint32_t bestScore = 0;
    for (uint32_t i = 0; i < (uint32_t)deviceMemoryInfo.memoryTypeCount; i++) {
        if (!(memReqs.memoryTypeBits & (1u << i))) continue;
        VkMemoryPropertyFlags flags = getMemoryPropertyFlags(i);
        if (!(flags & VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT)) continue;
        uint32_t score = 1;
        if (flags & VK_MEMORY_PROPERTY_HOST_COHERENT_BIT) score += 2;
        if (flags & VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT) score += 4;
        if (score > bestScore) {
            bestScore = score;
            memoryTypeIndex = i;
        }
    }
    if (memoryTypeIndex == MEMORY_TYPE_INDEX_INVALID) {
        swapchain->wrapper->vkDestroyImage(device, image, NULL);
        return VK_ERROR_INITIALIZATION_FAILED;
    }

    VkMemoryAllocateInfo allocInfo = {0};
    allocInfo.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
    allocInfo.allocationSize = memReqs.size;
    allocInfo.memoryTypeIndex = memoryTypeIndex;

    VkDeviceMemory memory = VK_NULL_HANDLE;
    result = swapchain->wrapper->vkAllocateMemory(device, &allocInfo, NULL, &memory);
    if (result != VK_SUCCESS) {
        swapchain->wrapper->vkDestroyImage(device, image, NULL);
        return result;
    }

    result = swapchain->wrapper->vkBindImageMemory(device, image, memory, 0);
    if (result != VK_SUCCESS) {
        swapchain->wrapper->vkFreeMemory(device, memory, NULL);
        swapchain->wrapper->vkDestroyImage(device, image, NULL);
        return result;
    }

    void* mappedPtr = NULL;
    result = swapchain->wrapper->vkMapMemory(device, memory, 0, VK_WHOLE_SIZE, 0, &mappedPtr);
    if (result != VK_SUCCESS || !mappedPtr) {
        swapchain->wrapper->vkFreeMemory(device, memory, NULL);
        swapchain->wrapper->vkDestroyImage(device, image, NULL);
        return result != VK_SUCCESS ? result : VK_ERROR_INITIALIZATION_FAILED;
    }

    VkImageSubresource subresource = {0};
    subresource.aspectMask = VK_IMAGE_ASPECT_COLOR_BIT;
    VkSubresourceLayout layout = {0};
    swapchain->wrapper->vkGetImageSubresourceLayout(device, image, &subresource, &layout);

    swapchainImage->image = image;
    swapchainImage->memory = memory;
    swapchainImage->mappedPtr = mappedPtr;
    swapchainImage->layout = layout;
    println("vortek: swapchain using CPU-copy window path (rowPitch=%llu)",
            (unsigned long long)layout.rowPitch);
    return VK_SUCCESS;
}

static VkResult createImage(VkDevice device, XWindowSwapchain* swapchain, XWindowSwapchain_Image* swapchainImage, bool cpuCopyFallback) {
    jboolean useHALPixelFormatBGRA8888 = swapchain->imageFormat == VK_FORMAT_B8G8R8A8_UNORM || swapchain->imageFormat == VK_FORMAT_B8G8R8A8_SRGB;
    AHardwareBuffer* hardwareBuffer = getWindowHardwareBuffer(swapchain->jmethods, swapchain->windowId, useHALPixelFormatBGRA8888);
    if (!hardwareBuffer) {
        println("vortek: swapchain window=%d has no AHardwareBuffer", swapchain->windowId);
        return VK_ERROR_INITIALIZATION_FAILED;
    }
    swapchain->hardwareBuffer = hardwareBuffer;

    AHardwareBuffer_Desc ahbDesc = {0};
    AHardwareBuffer_describe(hardwareBuffer, &ahbDesc);

    VkExternalFormatANDROID externalFormatAndroid = {0};
    externalFormatAndroid.sType = VK_STRUCTURE_TYPE_EXTERNAL_FORMAT_ANDROID;
    externalFormatAndroid.externalFormat = 0;

    VkExternalMemoryImageCreateInfo externalMemoryImageInfo = {0};
    externalMemoryImageInfo.sType = VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO;
    externalMemoryImageInfo.pNext = &externalFormatAndroid;
    externalMemoryImageInfo.handleTypes = VK_EXTERNAL_MEMORY_HANDLE_TYPE_ANDROID_HARDWARE_BUFFER_BIT_ANDROID;

    VkImageCreateInfo imageInfo = {0};
    imageInfo.sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO;
    imageInfo.pNext = &externalMemoryImageInfo;
    imageInfo.flags = VK_IMAGE_CREATE_ALIAS_BIT;
    imageInfo.imageType = VK_IMAGE_TYPE_2D;
    imageInfo.format = swapchain->imageFormat;
    imageInfo.extent.width = ahbDesc.width;
    imageInfo.extent.height = ahbDesc.height;
    imageInfo.extent.depth = 1;
    imageInfo.mipLevels = 1;
    imageInfo.arrayLayers = 1;
    imageInfo.samples = VK_SAMPLE_COUNT_1_BIT;
    imageInfo.tiling = VK_IMAGE_TILING_OPTIMAL;
    imageInfo.usage = swapchain->imageUsage;
    imageInfo.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
    imageInfo.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;

    VkImage image;
    VkDeviceMemory memory;
    VkResult result;

    result = swapchain->wrapper->vkCreateImage(device, &imageInfo, NULL, &image);
    if (result != VK_SUCCESS) {
        println("vortek: swapchain vkCreateImage failed result=%d format=%d %ux%u usage=0x%x",
            result, swapchain->imageFormat, imageInfo.extent.width, imageInfo.extent.height, swapchain->imageUsage);
        return result;
    }

    result = createImageMemory(swapchain->wrapper, device, image, hardwareBuffer, &memory);
    if (result != VK_SUCCESS && cpuCopyFallback) {
        // PanVK could not import the AHB (mapper/dma-buf limits); use a
        // driver-owned image and present through a CPU copy instead.
        swapchain->wrapper->vkDestroyImage(device, image, NULL);
        swapchain->cpuCopy = true;
        return createCpuCopyImage(device, swapchain, swapchainImage, &imageInfo);
    }
    if (result != VK_SUCCESS) {
        println("vortek: swapchain image memory import failed result=%d", result);
        swapchain->wrapper->vkDestroyImage(device, image, NULL);
        return result;
    }

    swapchainImage->image = image;
    swapchainImage->memory = memory;
    return VK_SUCCESS;
}

int getSurfaceMinImageCount() {
    return 1;
}

VkSurfaceFormatKHR* getSurfaceFormats(uint32_t* formatCount) {
    // Only 8-bit RGBA is advertised. A BGRA swapchain makes the window
    // AHardwareBuffer use HAL_PIXEL_FORMAT_BGRA_8888 (AHB format 5), which the
    // Mali EGL/gralloc path accepts but samples as pure black: the Vulkan
    // image contains the rendered frame, yet the GL compositor reads zeros.
    // AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM (format 1) is sampleable, so let
    // DXVK pick it and convert its BGRA back buffer in the presenter blit.
    static const VkFormat supportedFormats[] = {VK_FORMAT_R8G8B8A8_UNORM, VK_FORMAT_R8G8B8A8_SRGB};
    int supportedFormatCount = ARRAY_SIZE(supportedFormats);
    VkSurfaceFormatKHR* surfaceFormats = calloc(supportedFormatCount, sizeof(VkSurfaceFormatKHR));

    if (formatCount) *formatCount = supportedFormatCount;

    for (int i = 0; i < supportedFormatCount; i++) {
        surfaceFormats[i].format = supportedFormats[i];
        surfaceFormats[i].colorSpace = VK_COLOR_SPACE_SRGB_NONLINEAR_KHR;
    }

    return surfaceFormats;
}

XWindowSwapchain* XWindowSwapchain_create(VkDevice device, VulkanWrapper* wrapper, uint32_t graphicsQueueIndex, VkSwapchainCreateInfoKHR* swapchainInfo, JMethods* jmethods, int windowId, bool cpuCopyFallback) {
    XWindowSwapchain* swapchain = calloc(1, sizeof(XWindowSwapchain));
    swapchain->wrapper = wrapper;
    swapchain->device = device;
    swapchain->windowId = windowId;
    swapchain->imageCount = swapchainInfo->minImageCount;
    swapchain->images = calloc(swapchain->imageCount, sizeof(XWindowSwapchain_Image));
    swapchain->imageFormat = swapchainInfo->imageFormat;
    swapchain->imageUsage = swapchainInfo->imageUsage;
    memcpy(&swapchain->imageExtent, &swapchainInfo->imageExtent, sizeof(VkExtent2D));
    swapchain->jmethods = jmethods;
    getWindowExtent(jmethods, windowId, &swapchain->windowExtent);

    // DXVK takes the swapchain extent from the surface capabilities and uses
    // it as the back buffer size, while the images here are backed by the
    // window AHB. Wine can report an X window size that is out of sync with
    // the Win32 client rect (title bar offsets, fullscreen transition, or the
    // hidden 1x1 window used before a mode change), so an extent mismatch
    // makes every present invisible. Resize the X window to the requested
    // extent so the AHB matches the swapchain. PanVK keeps its own CPU-copy
    // path and must not be affected.
    if (!cpuCopyFallback && swapchain->imageExtent.width > 0 && swapchain->imageExtent.height > 0 &&
        (swapchain->windowExtent.width != swapchain->imageExtent.width ||
         swapchain->windowExtent.height != swapchain->imageExtent.height)) {
        VkExtent2D oldWindowExtent = swapchain->windowExtent;
        (*jmethods->env)->CallBooleanMethod(jmethods->env, jmethods->obj, jmethods->resizeWindow,
                                            windowId, (jint)swapchain->imageExtent.width,
                                            (jint)swapchain->imageExtent.height);
        getWindowExtent(jmethods, windowId, &swapchain->windowExtent);
        println("vortek: swapchain window=%d resize %ux%u -> %ux%u (requested %ux%u)",
                windowId, oldWindowExtent.width, oldWindowExtent.height,
                swapchain->windowExtent.width, swapchain->windowExtent.height,
                swapchain->imageExtent.width, swapchain->imageExtent.height);
    }

    println("vortek: swapchain window=%d format=%d extent=%ux%u window=%ux%u images=%d usage=0x%x",
            windowId, swapchain->imageFormat, swapchain->imageExtent.width, swapchain->imageExtent.height,
            swapchain->windowExtent.width, swapchain->windowExtent.height, swapchain->imageCount, swapchain->imageUsage);

    VkResult result;
    int createdImages = 0;
    for (int i = 0; i < swapchain->imageCount; i++) {
        result = createImage(device, swapchain, &swapchain->images[i], cpuCopyFallback);
        if (result != VK_SUCCESS) {
            println("vortek: swapchain create failed at image %d result=%d", i, result);
            goto error;
        }
        createdImages++;
    }

    swapchain->wrapper->vkGetDeviceQueue(device, graphicsQueueIndex, 0, &swapchain->queue);
    return swapchain;

error:
    for (int i = 0; i < createdImages; i++) {
        if (swapchain->images[i].mappedPtr) swapchain->wrapper->vkUnmapMemory(device, swapchain->images[i].memory);
        swapchain->wrapper->vkDestroyImage(device, swapchain->images[i].image, NULL);
        swapchain->wrapper->vkFreeMemory(device, swapchain->images[i].memory, NULL);
    }
    MEMFREE(swapchain->images);
    MEMFREE(swapchain);
    return NULL;
}

void XWindowSwapchain_destroy(VkDevice device, XWindowSwapchain* swapchain) {
    if (!swapchain) return;
    for (int i = 0; i < swapchain->imageCount; i++) {
        if (swapchain->images[i].mappedPtr) swapchain->wrapper->vkUnmapMemory(device, swapchain->images[i].memory);
        swapchain->wrapper->vkDestroyImage(device, swapchain->images[i].image, NULL);
        swapchain->wrapper->vkFreeMemory(device, swapchain->images[i].memory, NULL);
    }

    MEMFREE(swapchain->images);
    MEMFREE(swapchain);
}

VkResult XWindowSwapchain_acquireNextImage(XWindowSwapchain* swapchain, uint64_t timeout, VkSemaphore signalSemaphore, VkFence fence, uint32_t* imageIndex) {
    if (signalSemaphore || fence) {
        VkSubmitInfo submitInfo = {0};
        submitInfo.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO;
        if (signalSemaphore) {
            submitInfo.pSignalSemaphores = &signalSemaphore;
            submitInfo.signalSemaphoreCount = 1;
        }

        VkResult result = swapchain->wrapper->vkQueueSubmit(swapchain->queue, 1, &submitInfo, fence);
        if (result == VK_ERROR_DEVICE_LOST) return result;
    }

    VkExtent2D windowSize;
    getWindowExtent(swapchain->jmethods, swapchain->windowId, &windowSize);

    VkResult result = VK_SUCCESS;
    if (swapchain->windowExtent.width != windowSize.width || swapchain->windowExtent.height != windowSize.height) {
        // DXVK 1.x only rebuilds its presenter on VK_ERROR_OUT_OF_DATE_KHR;
        // VK_ERROR_SURFACE_LOST_KHR is treated as a terminal error and leaves
        // the game presenting through a dead swapchain (guest crash in
        // Present). Capture the new size so the next acquire succeeds even if
        // the client ignores the status, and let DXVK recreate the swapchain.
        println("vortek: swapchain window=%d out-of-date %ux%u -> %ux%u",
                swapchain->windowId, swapchain->windowExtent.width, swapchain->windowExtent.height,
                windowSize.width, windowSize.height);
        swapchain->windowExtent = windowSize;
        result = VK_ERROR_OUT_OF_DATE_KHR;
    }

    *imageIndex = 0;
    return result;
}

static void copyCpuImageToWindow(XWindowSwapchain* swapchain) {
    XWindowSwapchain_Image* image = &swapchain->images[0];
    if (!image->mappedPtr || !swapchain->hardwareBuffer) return;

    swapchain->wrapper->vkQueueWaitIdle(swapchain->queue);

    VkMappedMemoryRange range = {0};
    range.sType = VK_STRUCTURE_TYPE_MAPPED_MEMORY_RANGE;
    range.memory = image->memory;
    range.offset = 0;
    range.size = VK_WHOLE_SIZE;
    swapchain->wrapper->vkInvalidateMappedMemoryRanges(swapchain->device, 1, &range);

    AHardwareBuffer_Desc desc = {0};
    AHardwareBuffer_describe(swapchain->hardwareBuffer, &desc);
    if (desc.layers != 1 || desc.stride <= 0) return;

    void* dst = NULL;
    if (AHardwareBuffer_lock(swapchain->hardwareBuffer, AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN, -1, NULL, &dst) != 0 || !dst)
        return;

    size_t dstPitch = (size_t)desc.stride * 4;
    size_t srcPitch = (size_t)image->layout.rowPitch;
    size_t width = IMG_MIN(dstPitch, srcPitch);
    size_t rows = IMG_MIN((size_t)desc.height, (size_t)swapchain->imageExtent.height);
    const uint8_t* src = (const uint8_t*)image->mappedPtr + image->layout.offset;
    for (size_t y = 0; y < rows; y++)
        memcpy((uint8_t*)dst + y * dstPitch, src + y * srcPitch, width);

    AHardwareBuffer_unlock(swapchain->hardwareBuffer, NULL);
}

void XWindowSwapchain_presentImage(XWindowSwapchain* swapchain) {
    if (swapchain->cpuCopy) copyCpuImageToWindow(swapchain);
    (*swapchain->jmethods->env)->CallVoidMethod(swapchain->jmethods->env, swapchain->jmethods->obj,
                                                swapchain->jmethods->updateWindowContent, swapchain->windowId);
}
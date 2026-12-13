#include <sys/mman.h>
#include <sys/stat.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <malloc.h>
#include <unistd.h>

#include "texture_decoder.h"
#include "vulkan_helper.h"
#include "bc_decoder.h"
#include "string_utils.h"
#include "file_utils.h"

#define CACHE_DIR APP_CACHE_DIR "/vortek"
#define CACHE_MIN_IMAGE_WIDTH 1024
#define MAX_DECODE_IMAGE_DIMENSION 16384
#define STAGING_ALIGNMENT 16
#define MAX_RETAINED_STAGING_SIZE (32u << 20)

#define VK_FORMAT_BC_FLAG(f) (1 << (f - VK_FORMAT_BC1_RGB_UNORM_BLOCK))

static void destroyStagingBuffer(TextureDecoder* textureDecoder);
static void destroyPackScratch(TextureDecoder* textureDecoder);

bool isCanDecompressFormat(VkFormat format) {
    switch (format) {
        case VK_FORMAT_BC1_RGB_UNORM_BLOCK:
        case VK_FORMAT_BC1_RGB_SRGB_BLOCK:
        case VK_FORMAT_BC1_RGBA_UNORM_BLOCK:
        case VK_FORMAT_BC1_RGBA_SRGB_BLOCK:
        case VK_FORMAT_BC2_UNORM_BLOCK:
        case VK_FORMAT_BC2_SRGB_BLOCK:
        case VK_FORMAT_BC3_UNORM_BLOCK:
        case VK_FORMAT_BC3_SRGB_BLOCK:
        case VK_FORMAT_BC4_UNORM_BLOCK:
        case VK_FORMAT_BC4_SNORM_BLOCK:
        case VK_FORMAT_BC5_UNORM_BLOCK:
        case VK_FORMAT_BC5_SNORM_BLOCK:
        case VK_FORMAT_BC6H_UFLOAT_BLOCK:
        case VK_FORMAT_BC6H_SFLOAT_BLOCK:
        case VK_FORMAT_BC7_UNORM_BLOCK:
        case VK_FORMAT_BC7_SRGB_BLOCK:
            return true;
        default:
            return false;
    }
}

static void getBCInfo(VkFormat format, int* bcN, int* blockSize, bool* isNoAlphaU) {
    *isNoAlphaU = false;
    switch (format) {
        case VK_FORMAT_BC1_RGB_UNORM_BLOCK:
        case VK_FORMAT_BC1_RGB_SRGB_BLOCK:
            *isNoAlphaU = true;
        case VK_FORMAT_BC1_RGBA_UNORM_BLOCK:
        case VK_FORMAT_BC1_RGBA_SRGB_BLOCK:
            *blockSize = 8;
            *bcN = 1;
            break;
        case VK_FORMAT_BC2_UNORM_BLOCK:
        case VK_FORMAT_BC2_SRGB_BLOCK:
            *blockSize = 16;
            *bcN = 2;
            break;
        case VK_FORMAT_BC3_UNORM_BLOCK:
        case VK_FORMAT_BC3_SRGB_BLOCK:
            *blockSize = 16;
            *bcN = 3;
            break;
        case VK_FORMAT_BC4_UNORM_BLOCK:
            *isNoAlphaU = true;
        case VK_FORMAT_BC4_SNORM_BLOCK:
            *blockSize = 8;
            *bcN = 4;
            break;
        case VK_FORMAT_BC5_UNORM_BLOCK:
            *isNoAlphaU = true;
        case VK_FORMAT_BC5_SNORM_BLOCK:
            *blockSize = 16;
            *bcN = 5;
            break;
        case VK_FORMAT_BC6H_UFLOAT_BLOCK:
            *isNoAlphaU = true;   // unsigned variant
        case VK_FORMAT_BC6H_SFLOAT_BLOCK:
            *blockSize = 16;
            *bcN = 6;
            break;
        case VK_FORMAT_BC7_UNORM_BLOCK:
        case VK_FORMAT_BC7_SRGB_BLOCK:
            *blockSize = 16;
            *bcN = 7;
            break;
        default:
            *blockSize = 0;
            *bcN = 0;
            break;
    }
}

static void internalDestroyImage(VulkanWrapper* wrapper, VkDevice device, TextureDecoder_Image* targetImage) {
    if (targetImage->image) wrapper->vkDestroyImage(device, targetImage->image, NULL);
    MEMFREE(targetImage);
}

bool isSRGBDecompressFormat(VkFormat format) {
    switch (format) {
        case VK_FORMAT_BC1_RGB_SRGB_BLOCK:
        case VK_FORMAT_BC1_RGBA_SRGB_BLOCK:
        case VK_FORMAT_BC2_SRGB_BLOCK:
        case VK_FORMAT_BC3_SRGB_BLOCK:
        case VK_FORMAT_BC7_SRGB_BLOCK:
            return true;
        default:
            return false;
    }
}

static bool isColorBCFormat(VkFormat format) {
    switch (format) {
        case VK_FORMAT_BC1_RGB_UNORM_BLOCK:
        case VK_FORMAT_BC1_RGB_SRGB_BLOCK:
        case VK_FORMAT_BC1_RGBA_UNORM_BLOCK:
        case VK_FORMAT_BC1_RGBA_SRGB_BLOCK:
        case VK_FORMAT_BC2_UNORM_BLOCK:
        case VK_FORMAT_BC2_SRGB_BLOCK:
        case VK_FORMAT_BC3_UNORM_BLOCK:
        case VK_FORMAT_BC3_SRGB_BLOCK:
        case VK_FORMAT_BC7_UNORM_BLOCK:
        case VK_FORMAT_BC7_SRGB_BLOCK:
            return true;
        default:
            return false;
    }
}

static VkFormat getTargetFormat(VkFormat sourceFormat, bool lowMemory) {
    // Preserve the transfer function: decompressing an sRGB BC texture into a
    // linear target makes every sample too dark (the guest expects the sampler
    // to decode sRGB), which turns dark scenes black.
    if (isSRGBDecompressFormat(sourceFormat)) return DECOMPRESSED_FORMAT_SRGB;
    if (!lowMemory) return DECOMPRESSED_FORMAT;

    switch (sourceFormat) {
        case VK_FORMAT_BC1_RGB_UNORM_BLOCK:
        case VK_FORMAT_BC1_RGB_SRGB_BLOCK:
        case VK_FORMAT_BC1_RGBA_UNORM_BLOCK:
        case VK_FORMAT_BC1_RGBA_SRGB_BLOCK:
            return VK_FORMAT_A1R5G5B5_UNORM_PACK16;
        case VK_FORMAT_BC2_UNORM_BLOCK:
        case VK_FORMAT_BC2_SRGB_BLOCK:
        case VK_FORMAT_BC3_UNORM_BLOCK:
        case VK_FORMAT_BC3_SRGB_BLOCK:
        case VK_FORMAT_BC7_UNORM_BLOCK:
        case VK_FORMAT_BC7_SRGB_BLOCK:
            return VK_FORMAT_R4G4B4A4_UNORM_PACK16;
        case VK_FORMAT_BC4_UNORM_BLOCK:
            return VK_FORMAT_R8_UNORM;
        case VK_FORMAT_BC4_SNORM_BLOCK:
            return VK_FORMAT_R8_SNORM;
        case VK_FORMAT_BC5_UNORM_BLOCK:
            return VK_FORMAT_R8G8_UNORM;
        case VK_FORMAT_BC5_SNORM_BLOCK:
            return VK_FORMAT_R8G8_SNORM;
        default:
            return DECOMPRESSED_FORMAT;
    }
}

static uint32_t getTargetBytesPerPixel(VkFormat targetFormat) {
    switch (targetFormat) {
        case VK_FORMAT_R8_UNORM:
        case VK_FORMAT_R8_SNORM:
            return 1;
        case VK_FORMAT_R8G8_UNORM:
        case VK_FORMAT_R8G8_SNORM:
        case VK_FORMAT_A1R5G5B5_UNORM_PACK16:
        case VK_FORMAT_R4G4B4A4_UNORM_PACK16:
            return 2;
        default:
            return 4;
    }
}

static bool readCachedImage(TextureDecoder_Image* image, uint32_t width, uint32_t height, uint64_t hash, void* result, size_t resultSize) {
    char filename[128] = {0};
    sprintf(filename, CACHE_DIR "/%lx-%dx%d-%d-%d.imd", hash, width, height, image->format, image->targetFormat);

    createDirectory(CACHE_DIR);
    size_t size = (size_t)width * height * image->bytesPerPixel;
    if (size > resultSize) return false;
    return fileGetContents(filename, result, &size) ? true : false;
}

static void writeImageToCache(TextureDecoder* textureDecoder, TextureDecoder_Image* image, uint32_t width, uint32_t height, uint64_t hash, const void* data) {
    if (textureDecoder->imageCacheSize == 0) return;
    if (!data) return;
    createDirectory(CACHE_DIR);

    char* content = fileGetContents(CACHE_DIR "/.cache-size", NULL, NULL);
    uint64_t currentCacheSize = 0;
    if (content) {
        currentCacheSize = strtoll(content, NULL, 10);
        MEMFREE(content);
    }

    uint64_t maxCacheSize = (uint64_t)textureDecoder->imageCacheSize << 20;
    while (currentCacheSize > maxCacheSize) {
        FindFileInfo fileInfo = {0};
        if (findFirstFile(CACHE_DIR, &fileInfo) && remove(fileInfo.path) == 0) {
            currentCacheSize -= fileInfo.size;
        }
        else return;
    }

    char filename[128] = {0};
    sprintf(filename, CACHE_DIR "/%lx-%dx%d-%d-%d.imd", hash, width, height, image->format, image->targetFormat);
    size_t size = (size_t)width * height * image->bytesPerPixel;

    bool success = false;
    if (filePutContents(filename, (void*)data, size)) {
        currentCacheSize += size;
        char value[32] = {0};
        sprintf(value, "%ld", currentCacheSize);
        success = filePutContents(CACHE_DIR "/.cache-size", value, strlen(value));
    }

    if (!success) remove(filename);
}

static uint32_t getDeviceSupportedFormats(VulkanWrapper* wrapper, VkPhysicalDevice physicalDevice) {
    const VkFormat formats[] = {
        VK_FORMAT_BC1_RGB_UNORM_BLOCK,
        VK_FORMAT_BC1_RGB_SRGB_BLOCK,
        VK_FORMAT_BC1_RGBA_UNORM_BLOCK,
        VK_FORMAT_BC1_RGBA_SRGB_BLOCK,
        VK_FORMAT_BC2_UNORM_BLOCK,
        VK_FORMAT_BC2_SRGB_BLOCK,
        VK_FORMAT_BC3_UNORM_BLOCK,
        VK_FORMAT_BC3_SRGB_BLOCK,
        VK_FORMAT_BC4_UNORM_BLOCK,
        VK_FORMAT_BC4_SNORM_BLOCK,
        VK_FORMAT_BC5_UNORM_BLOCK,
        VK_FORMAT_BC5_SNORM_BLOCK
    };

    uint32_t flags = 0;
    for (int i = 0; i < ARRAY_SIZE(formats); i++) {
        VkFormatProperties formatProperties = {0};
        wrapper->vkGetPhysicalDeviceFormatProperties(physicalDevice, formats[i], &formatProperties);
        if (formatProperties.optimalTilingFeatures > 0) flags |= VK_FORMAT_BC_FLAG(formats[i]);
    }
    return flags;
}

static void destroyDecodeBuffer(TextureDecoder* textureDecoder) {
    if (textureDecoder->decompressedData) {
        textureDecoder->wrapper->vkUnmapMemory(textureDecoder->device, textureDecoder->memory);
        textureDecoder->decompressedData = NULL;
    }
    if (textureDecoder->buffer) {
        textureDecoder->wrapper->vkDestroyBuffer(textureDecoder->device, textureDecoder->buffer, NULL);
        textureDecoder->buffer = NULL;
    }
    if (textureDecoder->memory) {
        textureDecoder->wrapper->vkFreeMemory(textureDecoder->device, textureDecoder->memory, NULL);
        textureDecoder->memory = NULL;
    }
    textureDecoder->bufferSize = 0;
}

static bool createDecodeBuffer(TextureDecoder* textureDecoder, uint32_t dataSize) {
    destroyDecodeBuffer(textureDecoder);

    VkBufferCreateInfo bufferInfo = {0};
    bufferInfo.sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO;
    bufferInfo.size = dataSize;
    bufferInfo.usage = VK_BUFFER_USAGE_TRANSFER_SRC_BIT;

    VkBuffer buffer;
    VkResult result = textureDecoder->wrapper->vkCreateBuffer(textureDecoder->device, &bufferInfo, NULL, &buffer);
    if (result != VK_SUCCESS) goto error;
    textureDecoder->buffer = buffer;

    VkMemoryRequirements memReqs = {0};
    textureDecoder->wrapper->vkGetBufferMemoryRequirements(textureDecoder->device, buffer, &memReqs);

    VkMemoryAllocateInfo allocateInfo = {0};
    allocateInfo.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
    allocateInfo.allocationSize = memReqs.size;
    allocateInfo.memoryTypeIndex = getMemoryTypeIndex(memReqs.memoryTypeBits, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT);

    // Falling back to some arbitrary type here used to yield an unmapped pointer
    // that the BC decode workers then wrote through, killing the process.
    if (allocateInfo.memoryTypeIndex == MEMORY_TYPE_INDEX_INVALID) {
        println("vortek: no host-visible memory type for the BC decode buffer (bits=%x, %u types); disabling texture decode",
            memReqs.memoryTypeBits, textureDecoder->deviceSupportedFormats);
        destroyDecodeBuffer(textureDecoder);
        return false;
    }

    VkDeviceMemory memory;
    result = textureDecoder->wrapper->vkAllocateMemory(textureDecoder->device, &allocateInfo, NULL, &memory);
    if (result != VK_SUCCESS) goto error;
    textureDecoder->memory = memory;

    result = textureDecoder->wrapper->vkBindBufferMemory(textureDecoder->device, buffer, memory, 0);
    if (result != VK_SUCCESS) goto error;

    void* decompressedData;
    result = textureDecoder->wrapper->vkMapMemory(textureDecoder->device, memory, 0, memReqs.size, 0, &decompressedData);
    if (result != VK_SUCCESS) goto error;

    // bufferSize is only published once the whole chain succeeded; otherwise a
    // later image would think a usable decode buffer already exists.
    textureDecoder->decompressedData = decompressedData;
    textureDecoder->bufferSize = memReqs.size;
    return true;

error:
    destroyDecodeBuffer(textureDecoder);
    return false;
}

static void destroyCopyCommandBuffer(TextureDecoder* textureDecoder) {
    if (textureDecoder->commandBuffer) {
        textureDecoder->wrapper->vkFreeCommandBuffers(textureDecoder->device, textureDecoder->commandPool, 1, &textureDecoder->commandBuffer);
        textureDecoder->commandBuffer = NULL;
    }
    if (textureDecoder->commandPool) {
        textureDecoder->wrapper->vkDestroyCommandPool(textureDecoder->device, textureDecoder->commandPool, NULL);
        textureDecoder->commandPool = NULL;
    }
    if (textureDecoder->fence) {
        textureDecoder->wrapper->vkDestroyFence(textureDecoder->device, textureDecoder->fence, NULL);
        textureDecoder->fence = NULL;
    }
}

static bool createCopyCommandBuffer(TextureDecoder* textureDecoder, uint32_t graphicsQueueIndex) {
    VkCommandPoolCreateInfo commandPoolInfo = {0};
    commandPoolInfo.sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO;
    commandPoolInfo.flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
    commandPoolInfo.queueFamilyIndex = graphicsQueueIndex;

    VkResult result = textureDecoder->wrapper->vkCreateCommandPool(textureDecoder->device, &commandPoolInfo, NULL, &textureDecoder->commandPool);
    if (result != VK_SUCCESS) goto error;

    VkCommandBufferAllocateInfo commandBufferInfo = {0};
    commandBufferInfo.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO;
    commandBufferInfo.commandPool = textureDecoder->commandPool;
    commandBufferInfo.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
    commandBufferInfo.commandBufferCount = 1;

    result = textureDecoder->wrapper->vkAllocateCommandBuffers(textureDecoder->device, &commandBufferInfo, &textureDecoder->commandBuffer);
    if (result != VK_SUCCESS) goto error;

    VkFenceCreateInfo fenceInfo = {0};
    fenceInfo.sType = VK_STRUCTURE_TYPE_FENCE_CREATE_INFO;
    result = textureDecoder->wrapper->vkCreateFence(textureDecoder->device, &fenceInfo, NULL, &textureDecoder->fence);
    if (result != VK_SUCCESS) goto error;

    textureDecoder->wrapper->vkGetDeviceQueue(textureDecoder->device, graphicsQueueIndex, 0, &textureDecoder->queue);
    return true;

error:
    destroyCopyCommandBuffer(textureDecoder);
    return false;
}

TextureDecoder* TextureDecoder_create(VkContext* context, VkPhysicalDevice physicalDevice, VkDevice device, VkPhysicalDeviceFeatures* supportedFeatures) {
    if (supportedFeatures->textureCompressionBC) return NULL;
    TextureDecoder* textureDecoder = calloc(1, sizeof(TextureDecoder));
    textureDecoder->wrapper = context->wrapper;
    textureDecoder->device = device;
    textureDecoder->imageCacheSize = context->imageCacheSize;
    textureDecoder->threadPool = context->threadPool;
    textureDecoder->lowMemoryTextures = context->lowTexMem;

    createCopyCommandBuffer(textureDecoder, context->graphicsQueueIndex);
    if (context->driverID == VK_DRIVER_ID_SAMSUNG_PROPRIETARY) textureDecoder->deviceSupportedFormats = getDeviceSupportedFormats(textureDecoder->wrapper, physicalDevice);
    return textureDecoder;
}

void TextureDecoder_destroy(TextureDecoder* textureDecoder) {
    destroyDecodeBuffer(textureDecoder);
    destroyCopyCommandBuffer(textureDecoder);
    destroyStagingBuffer(textureDecoder);
    destroyPackScratch(textureDecoder);

    SparseArray64_free(&textureDecoder->images, true);
    SparseArray64_free(&textureDecoder->boundBuffers, true);
    ArrayDeque_free(&textureDecoder->bufferImageCopies, true);
    MEMFREE(textureDecoder);
}

// Resolves how many bytes BCDecoder_decode() will read out of the mapped memory
// for this copy and verifies that the whole range really is inside the
// allocation. The region, the buffer binding and the destination image all come
// from the client, so without this a single bad VkBufferImageCopy reads past the
// end of the dmabuf mapping and takes the process down.
static bool resolveCopySourceRange(const TextureDecoder_BufferImageCopy* copy, uint64_t mappedSize,
                                   uint64_t* outSrcOffset, uint64_t* outSrcSize) {
    const TextureDecoder_BoundBuffer* srcBuffer = copy->srcBuffer;
    const TextureDecoder_Image* dstImage = copy->dstImage;
    if (!srcBuffer || !srcBuffer->memory || !dstImage) return false;

    int bcN, blockSize;
    bool isNoAlphaU;
    getBCInfo(dstImage->format, &bcN, &blockSize, &isNoAlphaU);
    if (blockSize <= 0) return false;

    uint32_t width = copy->region.imageExtent.width;
    uint32_t height = copy->region.imageExtent.height;
    if (width == 0 || height == 0 || width > MAX_DECODE_IMAGE_DIMENSION || height > MAX_DECODE_IMAGE_DIMENSION) return false;

    uint64_t memoryOffset = srcBuffer->memoryOffset;
    uint64_t bufferOffset = copy->region.bufferOffset;

    if (memoryOffset > mappedSize || bufferOffset > mappedSize - memoryOffset) return false;
    uint64_t base = memoryOffset + bufferOffset;

    uint64_t blocksWide = ((uint64_t)width + BC_BLOCK - 1) / BC_BLOCK;
    uint64_t blocksHigh = ((uint64_t)height + BC_BLOCK - 1) / BC_BLOCK;

    uint64_t rowLength = copy->region.bufferRowLength ? copy->region.bufferRowLength : blocksWide;
    uint64_t imageHeight = copy->region.bufferImageHeight ? copy->region.bufferImageHeight : blocksHigh;
    if (rowLength < blocksWide || imageHeight < blocksHigh) return false;

    uint64_t requiredSize = (rowLength * (imageHeight - 1) + blocksWide) * (uint64_t)blockSize;
    if (requiredSize > mappedSize - base) return false;

    *outSrcOffset = base;
    *outSrcSize = requiredSize;
    return true;
}

// Copies `size` bytes out of a dmabuf mapping into ordinary heap memory.
//
// BCDecoder_decode() reads its source as BCColor and uint64_t, so the source
// pointer has to be naturally aligned. The mapping base is page aligned, but
// srcOffset = memoryOffset + region.bufferOffset is client supplied and need not
// be, which lands every one of those wide loads on a misaligned address.
// Strict alignment dmabuf mappings (Mali/MediaTek under the native driver)
// answer that with SIGBUS/BUS_ADRALN, whereas the Adreno driver quietly performs
// the unaligned access. Decoding from a copy removes the whole class of fault and
// keeps the reads inside the range already validated against the allocation size.
//
// The leading and trailing bytes are copied one at a time so the only wide loads
// taken from the mapping are 8 byte aligned.
static void copyFromMappedMemory(uint8_t* dst, const uint8_t* src, uint64_t size) {
    uint64_t head = (8u - ((uintptr_t)src & 7u)) & 7u;
    if (head > size) head = size;

    for (uint64_t i = 0; i < head; i++) dst[i] = src[i];

    const uint8_t* srcAligned = src + head;
    uint8_t* dstAligned = dst + head;
    uint64_t remaining = size - head;

    while (remaining >= 8) {
        uint64_t value;
        memcpy(&value, srcAligned, sizeof(value));
        memcpy(dstAligned, &value, sizeof(value));
        srcAligned += 8;
        dstAligned += 8;
        remaining -= 8;
    }

    for (uint64_t i = 0; i < remaining; i++) dstAligned[i] = srcAligned[i];
}

typedef struct CopyTask {
    uint8_t* dst;
    const uint8_t* src;
    uint64_t size;
} CopyTask;

static void copyTaskFunc(void* param) {
    CopyTask* task = param;
    copyFromMappedMemory(task->dst, task->src, task->size);
}

// Bulk source reads from a dmabuf mapping are the slowest part of a texture
// burst (uncached reads, one core). Split large ranges across the pool so the
// stalls are spread over several cores instead of blocking the request thread
// for tens of milliseconds per texture.
#define PARALLEL_COPY_MIN_SIZE (128u << 10)
#define PARALLEL_COPY_MAX_TASKS 8

static void copyMappedRange(TextureDecoder* textureDecoder, uint8_t* dst, const uint8_t* src, uint64_t size) {
    int taskCount = 1;
    if (textureDecoder->threadPool && size >= PARALLEL_COPY_MIN_SIZE) {
        taskCount = MIN(textureDecoder->threadPool->numThreads, PARALLEL_COPY_MAX_TASKS);
        if (taskCount < 2) taskCount = 1;
    }

    if (taskCount == 1) {
        copyFromMappedMemory(dst, src, size);
        return;
    }

    CopyTask tasks[PARALLEL_COPY_MAX_TASKS];
    uint64_t chunk = (size + taskCount - 1) / taskCount;
    int used = 0;
    for (int i = 0; i < taskCount; i++) {
        uint64_t offset = chunk * i;
        if (offset >= size) break;
        uint64_t length = MIN(chunk, size - offset);
        tasks[i].dst = dst + offset;
        tasks[i].src = src + offset;
        tasks[i].size = length;
        used++;
    }

    for (int i = 0; i < used; i++) ThreadPool_run(textureDecoder->threadPool, copyTaskFunc, &tasks[i]);
    ThreadPool_wait(textureDecoder->threadPool);
}

static void destroyStagingBuffer(TextureDecoder* textureDecoder) {
    if (textureDecoder->stagingData) {
        free(textureDecoder->stagingData);
        textureDecoder->stagingData = NULL;
    }
    textureDecoder->stagingSize = 0;
}

static bool ensureStagingBuffer(TextureDecoder* textureDecoder, uint64_t size) {
    if (size == 0 || size > UINT32_MAX) return false;
    if (textureDecoder->stagingData && textureDecoder->stagingSize >= size) return true;

    void* data = memalign(STAGING_ALIGNMENT, (size_t)size);
    if (!data) {
        destroyStagingBuffer(textureDecoder);
        return false;
    }

    // Only publish once the allocation succeeded, so a later copy does not see a
    // usable buffer that was never obtained.
    destroyStagingBuffer(textureDecoder);
    textureDecoder->stagingData = data;
    textureDecoder->stagingSize = (uint32_t)size;
    return true;
}

static void destroyPackScratch(TextureDecoder* textureDecoder) {
    if (textureDecoder->packScratch) {
        free(textureDecoder->packScratch);
        textureDecoder->packScratch = NULL;
    }
    textureDecoder->packScratchSize = 0;
}

static bool ensurePackScratch(TextureDecoder* textureDecoder, uint32_t size) {
    if (size == 0) return false;
    if (textureDecoder->packScratch && textureDecoder->packScratchSize >= size) return true;

    void* data = memalign(STAGING_ALIGNMENT, size);
    if (!data) return false;
    destroyPackScratch(textureDecoder);
    textureDecoder->packScratch = data;
    textureDecoder->packScratchSize = size;
    return true;
}

// Packing from the decoded BGRA words into the compact GPU formats used by the
// low-memory path. Channel order in the scratch is B,G,R,A; BC4/BC5 write their
// channels into the first bytes of each pixel, so those map to R,G directly.
#define PACK_STRIP_ROWS 256
#define PACK_STRIP_MAX_BYTES (16u << 20)

static void packBgraStrip(const uint8_t* src, uint8_t* dst, uint32_t width, uint32_t rows, VkFormat targetFormat) {
    uint32_t count = width * rows;
    switch (targetFormat) {
        case VK_FORMAT_R8_UNORM:
        case VK_FORMAT_R8_SNORM:
            for (uint32_t i = 0; i < count; i++) dst[i] = src[i * 4];
            break;
        case VK_FORMAT_R8G8_UNORM:
        case VK_FORMAT_R8G8_SNORM:
            for (uint32_t i = 0; i < count; i++) {
                dst[i * 2 + 0] = src[i * 4 + 0];
                dst[i * 2 + 1] = src[i * 4 + 1];
            }
            break;
        case VK_FORMAT_A1R5G5B5_UNORM_PACK16: {
            uint16_t* out = (uint16_t*)dst;
            for (uint32_t i = 0; i < count; i++) {
                uint8_t b = src[i * 4 + 0], g = src[i * 4 + 1];
                uint8_t r = src[i * 4 + 2], a = src[i * 4 + 3];
                out[i] = (uint16_t)((a >= 128 ? 0x8000 : 0) | ((r >> 3) << 10) | ((g >> 3) << 5) | (b >> 3));
            }
            break;
        }
        default: {
            uint16_t* out = (uint16_t*)dst;
            for (uint32_t i = 0; i < count; i++) {
                uint8_t b = src[i * 4 + 0], g = src[i * 4 + 1];
                uint8_t r = src[i * 4 + 2], a = src[i * 4 + 3];
                out[i] = (uint16_t)(((r >> 4) << 12) | ((g >> 4) << 8) | ((b >> 4) << 4) | (a >> 4));
            }
            break;
        }
    }
}

static bool decodePackedTexture(TextureDecoder* textureDecoder, const uint8_t* src, uint8_t* dst,
                                int width, int height, int bcN, bool isNoAlphaU,
                                size_t srcSize, VkFormat targetFormat) {
    const int blockSize = bcN == 1 ? 8 : 16;
    const int blocksWide = (width + BC_BLOCK - 1) / BC_BLOCK;

    int stripRows = PACK_STRIP_ROWS;
    if ((uint64_t)width * stripRows * 4 > PACK_STRIP_MAX_BYTES) {
        stripRows = (int)(PACK_STRIP_MAX_BYTES / ((uint32_t)width * 4)) & ~3;
        if (stripRows < BC_BLOCK) stripRows = BC_BLOCK;
    }

    uint32_t scratchSize = (uint32_t)width * stripRows * 4;
    if (!ensurePackScratch(textureDecoder, scratchSize)) return false;

    const uint32_t bpp = getTargetBytesPerPixel(targetFormat);
    for (int y = 0; y < height; y += stripRows) {
        int rows = MIN(stripRows, height - y);
        size_t srcOffset = (size_t)(y / BC_BLOCK) * blocksWide * blockSize;
        if (srcOffset >= srcSize) break;

        BCDecoder_decode(src + srcOffset, (uint8_t*)textureDecoder->packScratch, width, rows, bcN, isNoAlphaU,
                         srcSize - srcOffset, scratchSize, textureDecoder->threadPool);
        packBgraStrip((const uint8_t*)textureDecoder->packScratch,
                      dst + (size_t)y * width * bpp, width, rows, targetFormat);
    }
    return true;
}

// Upload batching. Every decoded copy used to cost its own vkQueueSubmit +
// vkWaitForFences, so a frame that queued hundreds of texture uploads paid
// hundreds of full GPU round-trips on the request-handler thread. Decode the
// copies into one staging buffer and flush them with a single submit per batch.
#define DECODE_BATCH_BYTES (24u << 20)
#define DECODE_BATCH_MAX_COPIES 64

typedef struct DecodeBatchEntry {
    VkImage image;
    VkImageLayout layout;
    VkBufferImageCopy region;
} DecodeBatchEntry;

static bool ensureDecodeBufferCapacity(TextureDecoder* textureDecoder, uint64_t size) {
    if (textureDecoder->decompressedData && textureDecoder->bufferSize >= size) return true;
    if (size > UINT32_MAX) return false;
    return createDecodeBuffer(textureDecoder, (uint32_t)size);
}

static bool decodeCopyToStaging(TextureDecoder* textureDecoder, TextureDecoder_BufferImageCopy* bufferImageCopy,
                                const uint8_t* imageData, uint64_t srcSize, uint32_t dstOffset,
                                DecodeBatchEntry* entry) {
    const uint32_t width = bufferImageCopy->region.imageExtent.width;
    const uint32_t height = bufferImageCopy->region.imageExtent.height;
    const uint32_t bpp = bufferImageCopy->dstImage->bytesPerPixel ? bufferImageCopy->dstImage->bytesPerPixel : 4;
    uint64_t imageSize = (uint64_t)width * height * bpp;
    if (imageSize == 0) return false;

    int bcN;
    int blockSize = 0;
    bool isNoAlphaU;
    getBCInfo(bufferImageCopy->dstImage->format, &bcN, &blockSize, &isNoAlphaU);
    if (blockSize <= 0) return false;
    if ((uint64_t)dstOffset + imageSize > textureDecoder->bufferSize) return false;

    uint8_t* dstData = (uint8_t*)textureDecoder->decompressedData + dstOffset;

    uint64_t blocksWide = ((uint64_t)width + BC_BLOCK - 1) / BC_BLOCK;
    uint64_t blocksHigh = ((uint64_t)height + BC_BLOCK - 1) / BC_BLOCK;
    uint64_t hashedSize = blocksWide * blocksHigh * blockSize;
    if (hashedSize > srcSize) hashedSize = srcSize;

    uint64_t hash = 0;
    bool isCachedImage = false;
    if (width >= CACHE_MIN_IMAGE_WIDTH && height >= CACHE_MIN_IMAGE_WIDTH) {
        hash = murmurHash64((const char*)imageData, hashedSize, bufferImageCopy->dstImage->format);
        isCachedImage = readCachedImage(bufferImageCopy->dstImage, width, height, hash, dstData,
                                        textureDecoder->bufferSize - dstOffset);
    }

    if (!isCachedImage) {
        if (bpp == 4) {
            BCDecoder_decode(imageData, dstData, width, height, bcN, isNoAlphaU,
                             srcSize, textureDecoder->bufferSize - dstOffset, textureDecoder->threadPool);
        }
        else {
            decodePackedTexture(textureDecoder, imageData, dstData, width, height, bcN, isNoAlphaU,
                                srcSize, bufferImageCopy->dstImage->targetFormat);
        }
        if (hash > 0) writeImageToCache(textureDecoder, bufferImageCopy->dstImage, width, height, hash, dstData);
    }

    entry->image = bufferImageCopy->dstImage->image;
    entry->layout = bufferImageCopy->dstImageLayout;
    entry->region = bufferImageCopy->region;
    entry->region.bufferOffset = dstOffset;
    entry->region.bufferRowLength = 0;
    entry->region.bufferImageHeight = 0;
    return true;
}

static void submitDecodeBatch(TextureDecoder* textureDecoder, DecodeBatchEntry* entries, int count) {
    if (count <= 0) return;

    // Uploading goes through vulkanWrapper, a process-wide table of driver
    // pointers. If this context's device was never brought up (or the table was
    // reset underneath us) those entries can be NULL/garbage, and calling one
    // faults with SEGV_MAPERR on the branch target. Bail out instead of
    // jumping into an unknown address.
    if (!textureDecoder->commandBuffer || !textureDecoder->buffer ||
        !textureDecoder->queue || !textureDecoder->wrapper->vkBeginCommandBuffer ||
        !textureDecoder->wrapper->vkCmdCopyBufferToImage || !textureDecoder->wrapper->vkEndCommandBuffer ||
        !textureDecoder->wrapper->vkQueueSubmit || !textureDecoder->wrapper->vkWaitForFences ||
        !textureDecoder->wrapper->vkResetFences) {
        println("vortek: BC decode upload skipped, incomplete decoder (cb=%p buf=%p q=%p)",
            textureDecoder->commandBuffer, textureDecoder->buffer, textureDecoder->queue);
        return;
    }

    VkCommandBufferBeginInfo beginInfo = {0};
    beginInfo.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO;
    beginInfo.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
    textureDecoder->wrapper->vkBeginCommandBuffer(textureDecoder->commandBuffer, &beginInfo);
    for (int i = 0; i < count; i++) {
        DecodeBatchEntry* entry = entries + i;
        textureDecoder->wrapper->vkCmdCopyBufferToImage(textureDecoder->commandBuffer, textureDecoder->buffer,
                                                        entry->image, entry->layout, 1, &entry->region);
    }
    textureDecoder->wrapper->vkEndCommandBuffer(textureDecoder->commandBuffer);

    VkSubmitInfo submitInfo = {0};
    submitInfo.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO;
    submitInfo.commandBufferCount = 1;
    submitInfo.pCommandBuffers = &textureDecoder->commandBuffer;
    textureDecoder->wrapper->vkQueueSubmit(textureDecoder->queue, 1, &submitInfo, textureDecoder->fence);
    textureDecoder->wrapper->vkWaitForFences(textureDecoder->device, 1, &textureDecoder->fence, VK_TRUE, UINT64_MAX);
    textureDecoder->wrapper->vkResetFences(textureDecoder->device, 1, &textureDecoder->fence);
}

void TextureDecoder_decodeAll(TextureDecoder* textureDecoder) {
    if (ArrayDeque_isEmpty(&textureDecoder->bufferImageCopies)) return;

    DecodeBatchEntry batch[DECODE_BATCH_MAX_COPIES];
    int batchCount = 0;
    uint32_t batchOffset = 0;

    // A burst usually uploads many textures from the same staging buffer; keep
    // that one dmabuf mapped for the whole burst instead of a mmap/munmap pair
    // per copy. Identity on ResourceMemory (not just fd) because fd numbers are
    // recycled after close.
    ResourceMemory* mappedMemory = NULL;
    void* mappedData = NULL;
    uint64_t mappedDataSize = 0;

    while (!ArrayDeque_isEmpty(&textureDecoder->bufferImageCopies)) {
        TextureDecoder_BufferImageCopy* bufferImageCopy = ArrayDeque_removeFirst(&textureDecoder->bufferImageCopies);
        if (!bufferImageCopy) break;

        // The copies hold raw pointers into the bound-buffer / image tables.
        // Those tables are compacted and the entries freed on destroy/unbind, so
        // re-validate instead of trusting the queued pointer.
        TextureDecoder_BoundBuffer* srcBuffer = bufferImageCopy->srcBuffer;
        TextureDecoder_Image* dstImage = bufferImageCopy->dstImage;
        if (!srcBuffer || !srcBuffer->memory || !dstImage) goto done;
        if (srcBuffer->memory->fd <= 0) goto done;

        // Same for the two tables: a copy may name an entry that has since been
        // removed, in which case the binding was invalidated by setting
        // srcBuffer/dstImage to NULL, but a copy created before that could still
        // point at freed memory. Cheap sanity check on the owning tables.
        if (!SparseArray64_indexOfValue(&textureDecoder->boundBuffers, srcBuffer)) goto done;
        if (!SparseArray64_indexOfValue(&textureDecoder->images, dstImage)) goto done;

        {
            uint64_t mappedSize = srcBuffer->memory->allocationSize;
            uint64_t srcOffset, srcSize;
            if (!resolveCopySourceRange(bufferImageCopy, mappedSize, &srcOffset, &srcSize)) goto done;

            void* bufferData;
            if (mappedData && srcBuffer->memory == mappedMemory && mappedSize == mappedDataSize) {
                bufferData = mappedData;
            }
            else {
                if (mappedData) {
                    munmap(mappedData, mappedDataSize);
                    mappedData = NULL;
                    mappedMemory = NULL;
                }
                bufferData = mmap(NULL, mappedSize, PROT_READ, MAP_SHARED, srcBuffer->memory->fd, 0);
                if (bufferData == MAP_FAILED) goto done;
                mappedData = bufferData;
                mappedDataSize = mappedSize;
                mappedMemory = srcBuffer->memory;
            }

            // The source range is copied into an aligned staging buffer before it is
            // decoded: BCDecoder_decode() reads it as uint64_t/BCColor, and an
            // unaligned srcOffset against a dmabuf mapping is a hard SIGBUS on
            // strict alignment devices.
            if (ensureStagingBuffer(textureDecoder, srcSize)) {
                copyMappedRange(textureDecoder, (uint8_t*)textureDecoder->stagingData,
                                (const uint8_t*)bufferData + srcOffset, srcSize);

                uint32_t width = bufferImageCopy->region.imageExtent.width;
                uint32_t height = bufferImageCopy->region.imageExtent.height;
                uint32_t bpp = bufferImageCopy->dstImage->bytesPerPixel ? bufferImageCopy->dstImage->bytesPerPixel : 4;
                uint64_t imageSize = (uint64_t)width * height * bpp;
                uint32_t alignedSize = (uint32_t)((imageSize + 63u) & ~(uint64_t)63u);

                // createDecodeBuffer() destroys the current decode buffer. Every
                // entry already decoded into this batch lives in that buffer, so a
                // growth must flush the batch first or those textures upload
                // uninitialized memory (black/missing textures in game).
                bool bufferNeedsGrow = !textureDecoder->decompressedData ||
                                       textureDecoder->bufferSize < (uint64_t)batchOffset + alignedSize;

                if (batchCount > 0 && (batchCount >= DECODE_BATCH_MAX_COPIES ||
                                       bufferNeedsGrow ||
                                       (uint64_t)batchOffset + alignedSize > DECODE_BATCH_BYTES)) {
                    submitDecodeBatch(textureDecoder, batch, batchCount);
                    batchCount = 0;
                    batchOffset = 0;
                }

                if (alignedSize > 0) {
                    if (!ensureDecodeBufferCapacity(textureDecoder, (uint64_t)batchOffset + alignedSize)) {
                        println("vortek: BC decode buffer allocation failed (%llu bytes)",
                                (unsigned long long)((uint64_t)batchOffset + alignedSize));
                    }
                    else if (decodeCopyToStaging(textureDecoder, bufferImageCopy,
                                                 (const uint8_t*)textureDecoder->stagingData, srcSize,
                                                 batchOffset, &batch[batchCount])) {
                        batchCount++;
                        batchOffset += alignedSize;
                    }
                }
            }
            else {
                println("vortek: skipped BC copy, no %llu byte staging buffer (srcOffset=%llu aligned=%d)",
                    (unsigned long long)srcSize, (unsigned long long)srcOffset,
                    (int)((srcOffset & 7u) == 0));
            }
        }

        done:
        MEMFREE(bufferImageCopy);
    }

    if (mappedData) munmap(mappedData, mappedDataSize);

    if (batchCount > 0) {
        submitDecodeBatch(textureDecoder, batch, batchCount);
    }

    // One oversized upload must not keep its staging copy pinned for the rest of
    // the process; the next one will reallocate if it needs the room again.
    if (textureDecoder->stagingSize > MAX_RETAINED_STAGING_SIZE) destroyStagingBuffer(textureDecoder);
}

void TextureDecoder_copyBufferToImage(TextureDecoder* textureDecoder, VkCommandBuffer commandBuffer, VkBuffer srcBuffer, VkImage dstImage, VkImageLayout dstImageLayout, uint32_t regionCount, VkBufferImageCopy* regions) {
    TextureDecoder_BoundBuffer* boundBuffer = SparseArray64_get(&textureDecoder->boundBuffers, (int64_t)srcBuffer);
    if (!boundBuffer) return;

    TextureDecoder_Image* targetImage = SparseArray64_get(&textureDecoder->images, (int64_t)dstImage);
    if (!targetImage) return;

    for (int i = 0; i < regionCount; i++) {
        TextureDecoder_BufferImageCopy* bufferImageCopy = calloc(1, sizeof(TextureDecoder_BufferImageCopy));
        bufferImageCopy->srcBuffer = boundBuffer;
        bufferImageCopy->dstImage = targetImage;
        bufferImageCopy->dstImageLayout = dstImageLayout;
        memcpy(&bufferImageCopy->region, &regions[i], sizeof(VkBufferImageCopy));
        ArrayDeque_addLast(&textureDecoder->bufferImageCopies, bufferImageCopy);
    }
}

void TextureDecoder_copyBufferToImage2(TextureDecoder* textureDecoder, VkCommandBuffer commandBuffer, VkBuffer srcBuffer, VkImage dstImage, VkImageLayout dstImageLayout, VkCopyBufferToImageInfo2* copyBufferToImageInfo) {
    TextureDecoder_BoundBuffer* boundBuffer = SparseArray64_get(&textureDecoder->boundBuffers, (int64_t)srcBuffer);
    if (!boundBuffer) return;

    TextureDecoder_Image* targetImage = SparseArray64_get(&textureDecoder->images, (int64_t)dstImage);
    if (!targetImage) return;

    for (int i = 0; i < copyBufferToImageInfo->regionCount; i++) {
        TextureDecoder_BufferImageCopy* bufferImageCopy = calloc(1, sizeof(TextureDecoder_BufferImageCopy));
        bufferImageCopy->srcBuffer = boundBuffer;
        bufferImageCopy->dstImage = targetImage;
        bufferImageCopy->dstImageLayout = dstImageLayout;

        const char* region = ((char*)&copyBufferToImageInfo->pRegions[i]) + offsetof(VkBufferImageCopy2, bufferOffset);
        memcpy(&bufferImageCopy->region, region, sizeof(VkBufferImageCopy));
        ArrayDeque_addLast(&textureDecoder->bufferImageCopies, bufferImageCopy);
    }
}

bool TextureDecoder_containsImage(TextureDecoder* textureDecoder, VkImage image) {
    return SparseArray64_indexOfKey(&textureDecoder->images, (int64_t)image) >= 0;
}

VkFormat TextureDecoder_getImageTargetFormat(TextureDecoder* textureDecoder, VkImage image) {
    TextureDecoder_Image* targetImage = SparseArray64_get(&textureDecoder->images, (int64_t)image);
    return targetImage ? targetImage->targetFormat : DECOMPRESSED_FORMAT;
}

VkResult TextureDecoder_createImage(TextureDecoder* textureDecoder, VkImageCreateInfo* imageInfo, VkImage* pImage) {
    *pImage = VK_NULL_HANDLE;
    VkResult result;
    if (!isCanDecompressFormat(imageInfo->format)) return VK_ERROR_FORMAT_NOT_SUPPORTED;

    VkFormat targetFormat = getTargetFormat(imageInfo->format, textureDecoder->lowMemoryTextures);
    // sRGB image formats are not required to support storage usage; keep the
    // linear target for images the guest may bind as UAVs.
    if ((imageInfo->usage & VK_IMAGE_USAGE_STORAGE_BIT) && isSRGBDecompressFormat(imageInfo->format))
        targetFormat = DECOMPRESSED_FORMAT;

    // D3D9 creates a linear BC image and samples it through an sRGB view for
    // textures with D3DSAMP_SRGBTEXTURE. The decompressed image and its view
    // format list must carry that sRGB variant too, otherwise the guest's
    // sRGB view gets rewritten to a linear format and every sample is decoded
    // as if it were linear (dark scenes turn black).
    VkImageFormatListCreateInfo* formatListInfo = findNextVkStructure(imageInfo->pNext, VK_STRUCTURE_TYPE_IMAGE_FORMAT_LIST_CREATE_INFO);
    VkFormat* viewFormats = formatListInfo && formatListInfo->pViewFormats ? (VkFormat*)formatListInfo->pViewFormats : NULL;
    bool srgbViews = false;
    if (viewFormats) {
        for (uint32_t i = 0; i < formatListInfo->viewFormatCount; i++) {
            if (isSRGBDecompressFormat(viewFormats[i])) { srgbViews = true; break; }
        }
    }
    if (srgbViews && isColorBCFormat(imageInfo->format) && !(imageInfo->usage & VK_IMAGE_USAGE_STORAGE_BIT)) {
        targetFormat = isSRGBDecompressFormat(imageInfo->format) ? DECOMPRESSED_FORMAT_SRGB : DECOMPRESSED_FORMAT;
    }

    uint32_t bytesPerPixel = getTargetBytesPerPixel(targetFormat);

    TextureDecoder_Image* newImage = calloc(1, sizeof(TextureDecoder_Image));
    newImage->format = imageInfo->format;
    newImage->targetFormat = targetFormat;
    newImage->bytesPerPixel = bytesPerPixel;
    newImage->width = imageInfo->extent.width;
    newImage->height = imageInfo->extent.height;

    imageInfo->format = newImage->targetFormat;
    BITMASK_UNSET(imageInfo->flags, VK_IMAGE_CREATE_BLOCK_TEXEL_VIEW_COMPATIBLE_BIT);

    if (viewFormats) {
        bool hasTargetFormat = false;
        for (uint32_t i = 0; i < formatListInfo->viewFormatCount; i++) {
            VkFormat viewFormat = viewFormats[i];
            if (isSRGBDecompressFormat(viewFormat))
                viewFormats[i] = DECOMPRESSED_FORMAT_SRGB;
            else if (srgbViews && isColorBCFormat(viewFormat))
                viewFormats[i] = DECOMPRESSED_FORMAT;
            else
                viewFormats[i] = getTargetFormat(viewFormat, textureDecoder->lowMemoryTextures);

            if (viewFormats[i] == newImage->targetFormat) hasTargetFormat = true;
        }
        if (!hasTargetFormat && formatListInfo->viewFormatCount > 0)
            viewFormats[0] = newImage->targetFormat;
    }

    VkImage image;
    result = textureDecoder->wrapper->vkCreateImage(textureDecoder->device, imageInfo, NULL, &image);
    if (result != VK_SUCCESS) goto error;;

    newImage->image = image;
    SparseArray64_put(&textureDecoder->images, (int64_t)image, newImage);

    *pImage = image;
    return result;

error:
    internalDestroyImage(textureDecoder->wrapper, textureDecoder->device, newImage);
    return result;
}

void TextureDecoder_destroyImage(TextureDecoder* textureDecoder, VkImage image) {
    TextureDecoder_Image* targetImage = SparseArray64_get(&textureDecoder->images, (int64_t)image);
    if (targetImage) {
        SparseArray64_remove(&textureDecoder->images, (int64_t)image);

        // Queued copies still point at this TextureDecoder_Image.
        for (int i = 0; i < textureDecoder->bufferImageCopies.size; i++) {
            TextureDecoder_BufferImageCopy* bufferImageCopy = textureDecoder->bufferImageCopies.elements[i];
            if (bufferImageCopy && bufferImageCopy->dstImage == targetImage) bufferImageCopy->dstImage = NULL;
        }

        internalDestroyImage(textureDecoder->wrapper, textureDecoder->device, targetImage);
    }
}

void TextureDecoder_addBoundBuffer(TextureDecoder* textureDecoder, ResourceMemory* memory, VkBuffer buffer, VkDeviceSize memoryOffset) {
    if (memory->fd <= 0) return;
    TextureDecoder_removeBoundBuffer(textureDecoder, buffer);

    TextureDecoder_BoundBuffer* boundBuffer = calloc(1, sizeof(TextureDecoder_BoundBuffer));
    boundBuffer->buffer = buffer;
    boundBuffer->memoryOffset = memoryOffset;
    boundBuffer->memory = memory;

    SparseArray64_put(&textureDecoder->boundBuffers, (int64_t)buffer, boundBuffer);
}

// Invalidates every queued copy that reads through this binding. decodeAll() then
// skips them instead of dereferencing a freed TextureDecoder_BoundBuffer.
static void TextureDecoder_invalidateCopies(TextureDecoder* textureDecoder, const TextureDecoder_BoundBuffer* boundBuffer) {
    for (int i = 0; i < textureDecoder->bufferImageCopies.size; i++) {
        TextureDecoder_BufferImageCopy* bufferImageCopy = textureDecoder->bufferImageCopies.elements[i];
        if (bufferImageCopy && bufferImageCopy->srcBuffer == boundBuffer) bufferImageCopy->srcBuffer = NULL;
    }
}

void TextureDecoder_removeBoundBuffer(TextureDecoder* textureDecoder, VkBuffer buffer) {
    TextureDecoder_BoundBuffer* boundBuffer = SparseArray64_get(&textureDecoder->boundBuffers, (int64_t)buffer);
    if (boundBuffer) {
        SparseArray64_remove(&textureDecoder->boundBuffers, (int64_t)buffer);
        TextureDecoder_invalidateCopies(textureDecoder, boundBuffer);
        MEMFREE(boundBuffer);
    }
}

// vkFreeMemory releases the ResourceMemory (and closes its fd) while deferred
// copies may still reference it. Drop those bindings and any queued copy that
// points at them, otherwise TextureDecoder_decodeAll() would later mmap a stale
// fd and read through a freed ResourceMemory.
void TextureDecoder_removeMemoryBoundBuffers(TextureDecoder* textureDecoder, ResourceMemory* resourceMemory) {
    if (!resourceMemory) return;

    for (int i = textureDecoder->boundBuffers.size-1; i >= 0; i--) {
        TextureDecoder_BoundBuffer* boundBuffer = textureDecoder->boundBuffers.entries[i].value;
        if (boundBuffer && boundBuffer->memory == resourceMemory) {
            SparseArray64_removeAt(&textureDecoder->boundBuffers, i);
            TextureDecoder_invalidateCopies(textureDecoder, boundBuffer);
            MEMFREE(boundBuffer);
        }
    }
}

bool TextureDecoder_isFormatSupported(TextureDecoder* textureDecoder, VkFormat format) {
    // Only formats this decoder can actually decode may be routed here. The
    // host may lack BC support entirely (Mali), but claiming BC6H/BC7/ETC2/
    // ASTC would make DXVK/UE4 create images this decoder cannot produce
    // (CreateTexture2D fails on a BC7 texture, for example).
    if (!isCanDecompressFormat(format)) return false;
    if (textureDecoder->deviceSupportedFormats > 0) {
        bool result = textureDecoder->deviceSupportedFormats & VK_FORMAT_BC_FLAG(format);
        if (result) return false;
    }
    return true;
}

bool isCompressedFormat(VkFormat format) {
    switch(format) {
        case VK_FORMAT_BC1_RGB_UNORM_BLOCK:
        case VK_FORMAT_BC1_RGB_SRGB_BLOCK:
        case VK_FORMAT_BC1_RGBA_UNORM_BLOCK:
        case VK_FORMAT_BC1_RGBA_SRGB_BLOCK:
        case VK_FORMAT_BC2_UNORM_BLOCK:
        case VK_FORMAT_BC2_SRGB_BLOCK:
        case VK_FORMAT_BC3_UNORM_BLOCK:
        case VK_FORMAT_BC3_SRGB_BLOCK:
        case VK_FORMAT_BC4_UNORM_BLOCK:
        case VK_FORMAT_BC4_SNORM_BLOCK:
        case VK_FORMAT_BC5_UNORM_BLOCK:
        case VK_FORMAT_BC5_SNORM_BLOCK:
        case VK_FORMAT_BC6H_UFLOAT_BLOCK:
        case VK_FORMAT_BC6H_SFLOAT_BLOCK:
        case VK_FORMAT_BC7_UNORM_BLOCK:
        case VK_FORMAT_BC7_SRGB_BLOCK:
        case VK_FORMAT_ETC2_R8G8B8_UNORM_BLOCK:
        case VK_FORMAT_ETC2_R8G8B8_SRGB_BLOCK:
        case VK_FORMAT_ETC2_R8G8B8A1_UNORM_BLOCK:
        case VK_FORMAT_ETC2_R8G8B8A1_SRGB_BLOCK:
        case VK_FORMAT_ETC2_R8G8B8A8_UNORM_BLOCK:
        case VK_FORMAT_ETC2_R8G8B8A8_SRGB_BLOCK:
        case VK_FORMAT_EAC_R11_UNORM_BLOCK:
        case VK_FORMAT_EAC_R11_SNORM_BLOCK:
        case VK_FORMAT_EAC_R11G11_UNORM_BLOCK:
        case VK_FORMAT_EAC_R11G11_SNORM_BLOCK:
        case VK_FORMAT_ASTC_4x4_UNORM_BLOCK:
        case VK_FORMAT_ASTC_4x4_SRGB_BLOCK:
        case VK_FORMAT_ASTC_5x4_UNORM_BLOCK:
        case VK_FORMAT_ASTC_5x4_SRGB_BLOCK:
        case VK_FORMAT_ASTC_5x5_UNORM_BLOCK:
        case VK_FORMAT_ASTC_5x5_SRGB_BLOCK:
        case VK_FORMAT_ASTC_6x5_UNORM_BLOCK:
        case VK_FORMAT_ASTC_6x5_SRGB_BLOCK:
        case VK_FORMAT_ASTC_6x6_UNORM_BLOCK:
        case VK_FORMAT_ASTC_6x6_SRGB_BLOCK:
        case VK_FORMAT_ASTC_8x5_UNORM_BLOCK:
        case VK_FORMAT_ASTC_8x5_SRGB_BLOCK:
        case VK_FORMAT_ASTC_8x6_UNORM_BLOCK:
        case VK_FORMAT_ASTC_8x6_SRGB_BLOCK:
        case VK_FORMAT_ASTC_8x8_UNORM_BLOCK:
        case VK_FORMAT_ASTC_8x8_SRGB_BLOCK:
        case VK_FORMAT_ASTC_10x5_UNORM_BLOCK:
        case VK_FORMAT_ASTC_10x5_SRGB_BLOCK:
        case VK_FORMAT_ASTC_10x6_UNORM_BLOCK:
        case VK_FORMAT_ASTC_10x6_SRGB_BLOCK:
        case VK_FORMAT_ASTC_10x8_UNORM_BLOCK:
        case VK_FORMAT_ASTC_10x8_SRGB_BLOCK:
        case VK_FORMAT_ASTC_10x10_UNORM_BLOCK:
        case VK_FORMAT_ASTC_10x10_SRGB_BLOCK:
        case VK_FORMAT_ASTC_12x10_UNORM_BLOCK:
        case VK_FORMAT_ASTC_12x10_SRGB_BLOCK:
        case VK_FORMAT_ASTC_12x12_UNORM_BLOCK:
        case VK_FORMAT_ASTC_12x12_SRGB_BLOCK:
            return true;
        default:
            return false;
    }
}

VkResult getCompressedImageFormatProperties(VkFormat format, VkImageFormatProperties* pImageFormatProperties) {
    if (isCanDecompressFormat(format)) {
        pImageFormatProperties->maxExtent.width = 16384;
        pImageFormatProperties->maxExtent.height = 16384;
        pImageFormatProperties->maxExtent.depth = 1;
        pImageFormatProperties->maxMipLevels = 15;
        pImageFormatProperties->maxArrayLayers = 2048;
        pImageFormatProperties->sampleCounts = VK_SAMPLE_COUNT_1_BIT;
        pImageFormatProperties->maxResourceSize = 1u << 31;
        return VK_SUCCESS;
    }
    else return VK_ERROR_FORMAT_NOT_SUPPORTED;
}
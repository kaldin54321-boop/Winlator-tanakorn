#ifndef VORTEK_XWINDOW_SWAPCHAIN_H
#define VORTEK_XWINDOW_SWAPCHAIN_H

#include <android/hardware_buffer.h>

#include "vortek.h"
#include "vulkan_wrapper.h"

typedef struct XWindowSwapchain_Image {
    VkImage image;
    VkDeviceMemory memory;
    // Set for the driver-owned fallback image: CPU mapping of the whole
    // allocation and the linear layout of its colour plane.
    void* mappedPtr;
    VkSubresourceLayout layout;
} XWindowSwapchain_Image;

typedef struct XWindowSwapchain {
    VulkanWrapper* wrapper;
    VkDevice device;
    AHardwareBuffer* hardwareBuffer;
    // PanVK cannot import the window AHB on gralloc stacks without a
    // reachable mapper; the fallback renders into a driver-owned linear
    // image and copies it into the AHB on present.
    bool cpuCopy;
    int windowId;
    XWindowSwapchain_Image* images;
    int imageCount;
    VkFormat imageFormat;
    VkExtent2D imageExtent;
    // Window size captured when the swapchain was created. imageExtent is the
    // client size DXVK asked for and may differ from the X window (title bar
    // / fullscreen transition), so only a real window resize may invalidate
    // the swapchain.
    VkExtent2D windowExtent;
    VkImageUsageFlags imageUsage;
    VkQueue queue;
    JMethods* jmethods;
} XWindowSwapchain;

extern void getWindowExtent(JMethods* jmethods, int windowId, VkExtent2D* extent);
extern int getSurfaceMinImageCount();
extern VkSurfaceFormatKHR* getSurfaceFormats(uint32_t* formatCount);

extern XWindowSwapchain* XWindowSwapchain_create(VkDevice device, VulkanWrapper* wrapper, uint32_t graphicsQueueIndex, VkSwapchainCreateInfoKHR* swapchainInfo, JMethods* jmethods, int windowId, bool cpuCopyFallback);
extern void XWindowSwapchain_destroy(VkDevice device, XWindowSwapchain* swapchain);
extern VkResult XWindowSwapchain_acquireNextImage(XWindowSwapchain* swapchain, uint64_t timeout, VkSemaphore signalSemaphore, VkFence fence, uint32_t* imageIndex);
extern void XWindowSwapchain_presentImage(XWindowSwapchain* swapchain);

#endif
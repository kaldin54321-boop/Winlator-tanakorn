#pragma once

// Renderer-neutral direct scanout (Android SurfaceControl / SurfaceFlinger).
// Pure NDK: dlsym'd ASurfaceControl_* / ASurfaceTransaction_* plus AHardwareBuffer_*.
// No GL/EGL/Vulkan calls and no render-thread coupling: the owner (GLRenderer)
// feeds buffers, geometry and cursor state; transactions apply inline.
//
// Ported from Bannerlator (winlator_bionic fork) ScanoutContext, trimmed to the
// geometry the Frost GL compositor already computes in Java.

#include <android/hardware_buffer.h>
#include <android/native_window.h>
#include <android/rect.h>
#include <android/log.h>
#include <atomic>
#include <mutex>
#include <cstdint>

#ifndef SCANOUT_LOG
#define SCANOUT_LOG(...) __android_log_print(ANDROID_LOG_DEBUG, "Winlator_Scanout", __VA_ARGS__)
#endif

class ScanoutContext {
public:
    bool loadApi();
    // Wraps the two sibling game/cursor windows as ASurfaceControls. Takes
    // ownership of (and releases) both ANativeWindows.
    void initFromWindows(ANativeWindow* gameWin, ANativeWindow* cursorWin);
    void destroy();

    // srcW/srcH describe the guest buffer; dst* is the on-screen rect in surface pixels.
    void setBuffer(AHardwareBuffer* ahb, int srcW, int srcH,
                   int dstX, int dstY, int dstW, int dstH, int fenceFd = -1);

    bool setCursorImage(void* pixels, short w, short h, short stride);
    bool setCursorPos(int x, int y, int hotX, int hotY, float scale);
    bool setCursorVisible(bool visible);
    void applyPendingCursor();

    void hideGame();

    bool isActive() const { return scanoutActive.load(); }
    std::atomic<bool> scanoutActive{false};

private:
    void releaseSurfaceControls();

    void* scanoutGameSC     = nullptr;
    void* scanoutCursorSC   = nullptr;
    void* scanoutCursorBuf  = nullptr;
    int32_t scanoutCursorBufW = 0;
    int32_t scanoutCursorBufH = 0;

    void* scanoutGameTx     = nullptr;
    void* scanoutTx         = nullptr;

    ARect scanoutLastSrc{};
    ARect scanoutLastDst{};
    bool  scanoutGeoDirty   = true;
    bool  gameScVisible     = false;

    bool  cursorImageDirty  = false;
    bool  cursorPosDirty    = false;
    bool  cursorVisDirty    = false;
    bool  cursorVisible     = true;
    int   pendingCursorX = 0, pendingCursorY = 0;
    int   pendingCursorHotX = 0, pendingCursorHotY = 0;
    float pendingCursorScale = 1.0f;

    bool  scanoutApiLoaded  = false;

    void* fnSCCreateFromWin = nullptr;
    void* fnSCRelease       = nullptr;
    void* fnSTCreate        = nullptr;
    void* fnSTDelete        = nullptr;
    void* fnSTApply         = nullptr;
    void* fnSTSetBuffer     = nullptr;
    void* fnSTSetZOrder     = nullptr;
    void* fnSTSetVisibility = nullptr;
    void* fnSTSetGeometry   = nullptr;
    void* fnSTSetTransparency = nullptr;

    std::mutex gameMutex;
    std::mutex cursorMutex;
};

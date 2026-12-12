// Direct scanout implementation. See scanout_context.h.
// Structure and API order follow Bannerlator's ScanoutContext (ScanoutContext.cpp),
// reduced to the geometry the Frost GLRenderer computes in Java.

#include "scanout_context.h"

#include <algorithm>
#include <dlfcn.h>
#include <unistd.h>
#include <android/api-level.h>

typedef void* (*pfn_SCCreateFromWindow)(ANativeWindow*, const char*);
typedef void  (*pfn_SCRelease)(void*);
typedef void* (*pfn_STCreate)();
typedef void  (*pfn_STDelete)(void*);
typedef void  (*pfn_STApply)(void*);
typedef void  (*pfn_STSetBuffer)(void*, void*, AHardwareBuffer*, int);
typedef void  (*pfn_STSetZOrder)(void*, void*, int32_t);
typedef void  (*pfn_STSetVisibility)(void*, void*, int8_t);
typedef void  (*pfn_STSetGeometry)(void*, void*, const ARect*, const ARect*, int32_t);
typedef void  (*pfn_STSetTransparency)(void*, void*, int8_t);

// X cursor pixels are 0xAARRGGBB words (B,G,R,A in memory); the cursor layer
// buffer is R8G8B8A8, so red and blue swap on the way in. Two-colour core
// cursors are mostly black/white, which hid this until full-colour cursors.
static inline void copyCursorRowBgraToRgba(uint32_t* dst, const uint32_t* src, int w) {
    for (int x = 0; x < w; ++x) {
        uint32_t p = src[x];
        dst[x] = (p & 0xff00ff00u) | ((p & 0xffu) << 16) | ((p >> 16) & 0xffu);
    }
}

bool ScanoutContext::loadApi() {
    if (scanoutApiLoaded) return fnSCCreateFromWin != nullptr;
    scanoutApiLoaded = true;
    if (android_get_device_api_level() < 29) {
        SCANOUT_LOG("loadApi: API < 29, unavailable");
        return false;
    }

    void* lib = dlopen("libandroid.so", RTLD_NOW | RTLD_NOLOAD);
    if (!lib) lib = dlopen("libandroid.so", RTLD_NOW);
    if (!lib) {
        SCANOUT_LOG("loadApi: dlopen failed: %s", dlerror());
        return false;
    }

    fnSCCreateFromWin  = dlsym(lib, "ASurfaceControl_createFromWindow");
    fnSCRelease        = dlsym(lib, "ASurfaceControl_release");
    fnSTCreate         = dlsym(lib, "ASurfaceTransaction_create");
    fnSTDelete         = dlsym(lib, "ASurfaceTransaction_delete");
    fnSTApply          = dlsym(lib, "ASurfaceTransaction_apply");
    fnSTSetBuffer      = dlsym(lib, "ASurfaceTransaction_setBuffer");
    fnSTSetZOrder      = dlsym(lib, "ASurfaceTransaction_setZOrder");
    fnSTSetVisibility  = dlsym(lib, "ASurfaceTransaction_setVisibility");
    fnSTSetGeometry    = dlsym(lib, "ASurfaceTransaction_setGeometry");
    fnSTSetTransparency = dlsym(lib, "ASurfaceTransaction_setBufferTransparency");

    bool coreOk = fnSCCreateFromWin && fnSCRelease &&
                  fnSTCreate && fnSTDelete && fnSTApply &&
                  fnSTSetBuffer && fnSTSetVisibility && fnSTSetGeometry;
    if (!coreOk) {
        SCANOUT_LOG("loadApi: core symbols missing");
        fnSCCreateFromWin = fnSCRelease = fnSTCreate = fnSTDelete = fnSTApply =
        fnSTSetBuffer = fnSTSetZOrder = fnSTSetVisibility = fnSTSetGeometry = nullptr;
        return false;
    }
    SCANOUT_LOG("loadApi: OK");
    return true;
}

#define SC_CREATE(win, name)   ((pfn_SCCreateFromWindow)fnSCCreateFromWin)((win),(name))
#define SC_RELEASE(sc)         ((pfn_SCRelease)fnSCRelease)((sc))
#define ST_CREATE()            ((pfn_STCreate)fnSTCreate)()
#define ST_DELETE(t)           ((pfn_STDelete)fnSTDelete)((t))
#define ST_APPLY(t)            ((pfn_STApply)fnSTApply)((t))
#define ST_SETBUF(t,sc,b,f)    ((pfn_STSetBuffer)fnSTSetBuffer)((t),(sc),(b),(f))
#define ST_SETZORDER(t,sc,z)   if(fnSTSetZOrder) ((pfn_STSetZOrder)fnSTSetZOrder)((t),(sc),(z))
#define ST_SETVIS(t,sc,v)      ((pfn_STSetVisibility)fnSTSetVisibility)((t),(sc),(v))
#define ST_SETGEO(t,sc,s,d,r)  ((pfn_STSetGeometry)fnSTSetGeometry)((t),(sc),(s),(d),(r))

static inline bool arectEq(const ARect& a, const ARect& b) {
    return a.left==b.left && a.top==b.top && a.right==b.right && a.bottom==b.bottom;
}

void ScanoutContext::initFromWindows(ANativeWindow* gameWin, ANativeWindow* cursorWin) {
    if (scanoutActive.load()) destroy();
    if (!loadApi()) {
        ANativeWindow_release(gameWin);
        ANativeWindow_release(cursorWin);
        return;
    }

    scanoutGameSC   = SC_CREATE(gameWin,   "winlator_game_buf");
    scanoutCursorSC = SC_CREATE(cursorWin, "winlator_cursor_buf");
    ANativeWindow_release(gameWin);
    ANativeWindow_release(cursorWin);

    if (!scanoutGameSC || !scanoutCursorSC) {
        SCANOUT_LOG("initFromWindows: SC creation failed");
        releaseSurfaceControls();
        return;
    }

    void* setupTx = ST_CREATE();
    if (!setupTx) {
        SCANOUT_LOG("initFromWindows: setup transaction creation failed");
        releaseSurfaceControls();
        return;
    }
    ST_SETZORDER(setupTx, scanoutGameSC,   0);
    ST_SETVIS(setupTx, scanoutGameSC,   0);
    ST_SETZORDER(setupTx, scanoutCursorSC, 1);
    ST_SETVIS(setupTx, scanoutCursorSC, 0);
    if (fnSTSetTransparency)
        ((pfn_STSetTransparency)fnSTSetTransparency)(setupTx, scanoutGameSC, 0 /* OPAQUE */);
    ST_APPLY(setupTx);
    ST_DELETE(setupTx);

    scanoutGameTx = ST_CREATE();
    scanoutTx     = ST_CREATE();
    if (!scanoutGameTx || !scanoutTx) {
        SCANOUT_LOG("initFromWindows: persistent transaction creation failed");
        if (scanoutGameTx) { ST_DELETE(scanoutGameTx); scanoutGameTx = nullptr; }
        if (scanoutTx)     { ST_DELETE(scanoutTx);     scanoutTx     = nullptr; }
        releaseSurfaceControls();
        return;
    }

    scanoutLastSrc = {};
    scanoutLastDst = {};
    scanoutGeoDirty = true;
    gameScVisible   = false;
    cursorVisible   = true;
    cursorVisDirty  = false;
    scanoutActive.store(true);
    SCANOUT_LOG("initFromWindows: OK");
}

void ScanoutContext::releaseSurfaceControls() {
    if (scanoutGameSC)   { SC_RELEASE(scanoutGameSC);   scanoutGameSC = nullptr; }
    if (scanoutCursorSC) { SC_RELEASE(scanoutCursorSC); scanoutCursorSC = nullptr; }
}

void ScanoutContext::destroy() {
    if (!scanoutActive.load()) return;
    scanoutActive.store(false);

    if (scanoutGameSC || scanoutCursorSC) {
        void* t = ST_CREATE();
        if (t) {
            if (scanoutGameSC)   ST_SETVIS(t, scanoutGameSC,   0);
            if (scanoutCursorSC) ST_SETVIS(t, scanoutCursorSC, 0);
            ST_APPLY(t);
            ST_DELETE(t);
        }
    }

    if (scanoutGameTx) { ST_DELETE(scanoutGameTx); scanoutGameTx = nullptr; }
    if (scanoutTx)     { ST_DELETE(scanoutTx);     scanoutTx     = nullptr; }

    releaseSurfaceControls();

    if (scanoutCursorBuf) {
        AHardwareBuffer_release(reinterpret_cast<AHardwareBuffer*>(scanoutCursorBuf));
        scanoutCursorBuf = nullptr;
    }
    scanoutCursorBufW = scanoutCursorBufH = 0;
    gameScVisible  = false;
    scanoutGeoDirty = true;
}

void ScanoutContext::hideGame() {
    std::lock_guard<std::mutex> lk(gameMutex);
    if (!scanoutActive.load() || !scanoutGameTx || !scanoutGameSC || !gameScVisible) return;
    ST_SETVIS(scanoutGameTx, scanoutGameSC, 0);
    ST_APPLY(scanoutGameTx);
    gameScVisible = false;
}

void ScanoutContext::setBuffer(AHardwareBuffer* ahb, int srcW, int srcH,
                               int dstX, int dstY, int dstW, int dstH, int fenceFd) {
    if (!scanoutActive.load() || !scanoutGameSC || !ahb || !scanoutGameTx) {
        if (fenceFd >= 0) close(fenceFd);
        return;
    }

    // SurfaceFlinger's Skia RenderEngine can only wrap an AHardwareBuffer as a
    // regular GL texture when the format is RGBA_8888. Anything else (BGRA,
    // RGBX, ...) is turned into an external OES texture, Skia fails to build
    // an SkImage from it, and its LOG_ALWAYS_FATAL kills SurfaceFlinger (the
    // device reboots). Never hand such a buffer to the compositor.
    AHardwareBuffer_Desc desc{};
    AHardwareBuffer_describe(ahb, &desc);
    if (desc.format != AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM ||
        (desc.usage & AHARDWAREBUFFER_USAGE_PROTECTED_CONTENT) != 0) {
        static bool loggedUnsupportedFormat = false;
        if (!loggedUnsupportedFormat) {
            loggedUnsupportedFormat = true;
            SCANOUT_LOG("setBuffer: refusing non-RGBA buffer format=%d usage=0x%llx (%ux%u)",
                        (int)desc.format, (unsigned long long)desc.usage, desc.width, desc.height);
        }
        if (fenceFd >= 0) close(fenceFd);
        return;
    }

    AHardwareBuffer_acquire(ahb);

    std::lock_guard<std::mutex> lk(gameMutex);
    void* t = scanoutGameTx;

    ARect src{0, 0, srcW > 0 ? srcW : dstW, srcH > 0 ? srcH : dstH};
    ARect dst{dstX, dstY, dstX + dstW, dstY + dstH};

    ST_SETBUF(t, scanoutGameSC, ahb, fenceFd);

    if (scanoutGeoDirty || !arectEq(src, scanoutLastSrc) || !arectEq(dst, scanoutLastDst)) {
        ST_SETGEO(t, scanoutGameSC, &src, &dst, 0);
        scanoutLastSrc = src;
        scanoutLastDst = dst;
        scanoutGeoDirty = false;
    }
    if (!gameScVisible) {
        ST_SETVIS(t, scanoutGameSC, 1);
        gameScVisible = true;
    }

    ST_APPLY(t);
    AHardwareBuffer_release(ahb);
}

bool ScanoutContext::setCursorImage(void* pixels, short w, short h, short stride) {
    if (!scanoutActive.load() || !scanoutCursorSC || !pixels || w <= 0 || h <= 0) return false;
    if (stride <= 0) stride = w;

    std::lock_guard<std::mutex> lk(cursorMutex);

    auto* curBuf = reinterpret_cast<AHardwareBuffer**>(&scanoutCursorBuf);
    if (*curBuf && (scanoutCursorBufW != w || scanoutCursorBufH != h)) {
        AHardwareBuffer_release(*curBuf);
        *curBuf = nullptr;
    }
    if (!*curBuf) {
        AHardwareBuffer_Desc d{};
        d.width  = (uint32_t)w;
        d.height = (uint32_t)h;
        d.layers = 1;
        d.format = AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM;
        d.usage  = AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN |
                   AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE;
        if (AHardwareBuffer_allocate(&d, curBuf) != 0) return false;
        scanoutCursorBufW = w;
        scanoutCursorBufH = h;
    }

    AHardwareBuffer_Desc dstDesc{};
    AHardwareBuffer_describe(*curBuf, &dstDesc);
    uint32_t dstStride = dstDesc.stride;

    void* dst = nullptr;
    if (AHardwareBuffer_lock(*curBuf, AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN,
            -1, nullptr, &dst) != 0) return false;
    const uint32_t* src = reinterpret_cast<const uint32_t*>(pixels);
    auto* dstPx = reinterpret_cast<uint32_t*>(dst);
    for (int row = 0; row < h; ++row)
        copyCursorRowBgraToRgba(dstPx + (size_t)row * dstStride,
                                src   + (size_t)row * (uint32_t)stride, w);
    AHardwareBuffer_unlock(*curBuf, nullptr);

    cursorImageDirty = true;
    return true;
}

bool ScanoutContext::setCursorPos(int x, int y, int hotX, int hotY, float scale) {
    if (!scanoutActive.load() || !scanoutCursorSC) return false;
    if (scanoutCursorBufW <= 0 || scanoutCursorBufH <= 0) return false;
    if (!(scale > 0.01f)) scale = 1.0f;
    std::lock_guard<std::mutex> lk(cursorMutex);
    pendingCursorX = x;
    pendingCursorY = y;
    pendingCursorHotX = hotX;
    pendingCursorHotY = hotY;
    pendingCursorScale = scale;
    cursorPosDirty = true;
    return true;
}

bool ScanoutContext::setCursorVisible(bool visible) {
    if (!scanoutActive.load() || !scanoutCursorSC) return false;
    std::lock_guard<std::mutex> lk(cursorMutex);
    if (cursorVisible == visible) return false;
    cursorVisible = visible;
    cursorVisDirty = true;
    return true;
}

void ScanoutContext::applyPendingCursor() {
    std::lock_guard<std::mutex> lk(cursorMutex);

    bool hasImage = cursorImageDirty; cursorImageDirty = false;
    bool hasPos   = cursorPosDirty;   cursorPosDirty   = false;
    bool hasVis   = cursorVisDirty;   cursorVisDirty   = false;
    int cx = pendingCursorX, cy = pendingCursorY;
    int chx = pendingCursorHotX, chy = pendingCursorHotY;
    float scale = pendingCursorScale;
    bool vis = cursorVisible;

    if (!hasImage && !hasPos && !hasVis) return;

    void* t = scanoutTx;
    if (!t) return;

    auto* curBuf = reinterpret_cast<AHardwareBuffer*>(scanoutCursorBuf);
    if (hasImage && scanoutCursorSC && curBuf) {
        ST_SETBUF(t, scanoutCursorSC, curBuf, -1);
        if (vis) ST_SETVIS(t, scanoutCursorSC, 1);
    }

    if (hasPos && scanoutCursorSC && scanoutCursorBufW > 0) {
        int curW = (int)(scanoutCursorBufW * scale);
        int curH = (int)(scanoutCursorBufH * scale);
        int px = std::max(0, (int)(cx - chx * scale));
        int py = std::max(0, (int)(cy - chy * scale));
        ARect src{0, 0, scanoutCursorBufW, scanoutCursorBufH};
        ARect dst{px, py, px + curW, py + curH};
        ST_SETGEO(t, scanoutCursorSC, &src, &dst, 0);
    }

    if (hasVis && scanoutCursorSC) {
        ST_SETVIS(t, scanoutCursorSC, vis ? 1 : 0);
    }

    ST_APPLY(t);
}

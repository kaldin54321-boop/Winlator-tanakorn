// JNI helpers for com.winlator.renderer.ScanoutBuffer: a renderable RGBA_8888
// AHardwareBuffer used as the Native Rendering scanout target.
//
// RGBA_8888 is deliberate. SurfaceFlinger's Skia RenderEngine only imports
// RGBA_8888 AHBs as a GL_TEXTURE_2D; every other format is turned into an
// external texture and Skia then aborts the whole SurfaceFlinger process
// (observed as a device reboot on Adreno when BGRA_8888 layers were scanned
// out). GPU_SAMPLED_IMAGE is required for that import; COMPOSER_OVERLAY is
// intentionally absent (it changes the gralloc layout and can make the 2D
// import fail, tripping the same abort).

#define EGL_EGLEXT_PROTOTYPES
#define GL_GLEXT_PROTOTYPES

#include <jni.h>
#include <android/hardware_buffer.h>
#include <android/log.h>
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES2/gl2.h>
#include <GLES2/gl2ext.h>
#include <unistd.h>

#define TAG "ScanoutBuffer"

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_winlator_renderer_ScanoutBuffer_nativeCreateHardwareBuffer(
        JNIEnv*, jclass, jint width, jint height) {
    if (width <= 0 || height <= 0) return 0;

    AHardwareBuffer_Desc desc = {0};
    desc.width = (uint32_t)width;
    desc.height = (uint32_t)height;
    desc.layers = 1;
    desc.format = AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM;
    desc.usage = AHARDWAREBUFFER_USAGE_GPU_COLOR_OUTPUT | AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE;

    AHardwareBuffer* buffer = nullptr;
    if (AHardwareBuffer_allocate(&desc, &buffer) != 0) {
        __android_log_print(ANDROID_LOG_ERROR, TAG, "allocate %dx%d failed", width, height);
        return 0;
    }
    return (jlong)buffer;
}

JNIEXPORT void JNICALL
Java_com_winlator_renderer_ScanoutBuffer_nativeDestroyHardwareBuffer(JNIEnv*, jclass, jlong ptr) {
    if (ptr) AHardwareBuffer_release((AHardwareBuffer*)ptr);
}

JNIEXPORT jlong JNICALL
Java_com_winlator_renderer_ScanoutBuffer_nativeCreateImageKHR(
        JNIEnv*, jclass, jlong ahbPtr, jint textureId) {
    AHardwareBuffer* buffer = (AHardwareBuffer*)ahbPtr;
    if (!buffer || textureId <= 0) return 0;

    AHardwareBuffer_acquire(buffer);
    EGLClientBuffer clientBuffer = eglGetNativeClientBufferANDROID(buffer);
    if (!clientBuffer) {
        __android_log_print(ANDROID_LOG_ERROR, TAG, "eglGetNativeClientBufferANDROID failed 0x%x", eglGetError());
        AHardwareBuffer_release(buffer);
        return 0;
    }

    const EGLint attribs[] = {EGL_IMAGE_PRESERVED_KHR, EGL_TRUE, EGL_NONE};
    EGLDisplay display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    EGLImageKHR image = eglCreateImageKHR(display, EGL_NO_CONTEXT, EGL_NATIVE_BUFFER_ANDROID,
                                          clientBuffer, attribs);
    if (image == EGL_NO_IMAGE_KHR) {
        __android_log_print(ANDROID_LOG_ERROR, TAG, "eglCreateImageKHR failed 0x%x", eglGetError());
        AHardwareBuffer_release(buffer);
        return 0;
    }

    glBindTexture(GL_TEXTURE_2D, textureId);
    glEGLImageTargetTexture2DOES(GL_TEXTURE_2D, image);
    glBindTexture(GL_TEXTURE_2D, 0);
    return (jlong)image;
}

JNIEXPORT void JNICALL
Java_com_winlator_renderer_ScanoutBuffer_nativeDestroyImageKHR(JNIEnv*, jclass, jlong ptr) {
    if (!ptr) return;
    EGLDisplay display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    eglDestroyImageKHR(display, (EGLImageKHR)ptr);
}

// Flush pending GL work and export an acquire fence for the scanout buffer.
// Returns -1 when the driver has no native-fence support (callers present
// without one).
JNIEXPORT jint JNICALL
Java_com_winlator_renderer_ScanoutBuffer_nativeCreateFenceFd(JNIEnv*, jclass) {
    // Extension entry point: not exported by the NDK's libEGL stub.
    typedef EGLint (*PFN_eglDupNativeFenceFDANDROID)(EGLDisplay, EGLSyncKHR);
    static PFN_eglDupNativeFenceFDANDROID dupNativeFenceFd =
        (PFN_eglDupNativeFenceFDANDROID)eglGetProcAddress("eglDupNativeFenceFDANDROID");
    if (!dupNativeFenceFd) return -1;

    EGLDisplay display = eglGetCurrentDisplay();
    if (display == EGL_NO_DISPLAY) return -1;

    EGLSyncKHR sync = eglCreateSyncKHR(display, EGL_SYNC_NATIVE_FENCE_ANDROID, nullptr);
    if (sync == EGL_NO_SYNC_KHR) return -1;

    glFlush();
    int fd = dupNativeFenceFd(display, sync);
    eglDestroySyncKHR(display, sync);
    return fd;
}

} // extern "C"

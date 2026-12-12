// JNI bridge for ScanoutContext, driven by com.winlator.renderer.DirectScanout.

#include <jni.h>
#include <unistd.h>
#include <android/native_window_jni.h>
#include "scanout_context.h"

static inline ScanoutContext* ctx(jlong handle) {
    return reinterpret_cast<ScanoutContext*>(handle);
}

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_winlator_renderer_DirectScanout_nativeInit(JNIEnv*, jobject) {
    return reinterpret_cast<jlong>(new ScanoutContext());
}

JNIEXPORT void JNICALL
Java_com_winlator_renderer_DirectScanout_nativeSetWindows(
        JNIEnv* env, jobject, jlong handle, jobject gameSurface, jobject cursorSurface) {
    auto* c = ctx(handle);
    if (!c || !gameSurface || !cursorSurface) return;
    ANativeWindow* gw = ANativeWindow_fromSurface(env, gameSurface);
    ANativeWindow* cw = ANativeWindow_fromSurface(env, cursorSurface);
    if (!gw || !cw) {
        if (gw) ANativeWindow_release(gw);
        if (cw) ANativeWindow_release(cw);
        return;
    }
    c->initFromWindows(gw, cw);
}

JNIEXPORT void JNICALL
Java_com_winlator_renderer_DirectScanout_nativeSetBuffer(
        JNIEnv*, jobject, jlong handle, jlong ahbPtr,
        jint srcW, jint srcH, jint x, jint y, jint w, jint h, jint fenceFd) {
    auto* c = ctx(handle);
    if (c && ahbPtr)
        c->setBuffer(reinterpret_cast<AHardwareBuffer*>(ahbPtr), srcW, srcH, x, y, w, h, fenceFd);
    else if (fenceFd >= 0)
        close(fenceFd);
}

JNIEXPORT void JNICALL
Java_com_winlator_renderer_DirectScanout_nativeSetCursorImage(
        JNIEnv* env, jobject, jlong handle, jobject buf, jshort w, jshort h, jshort stride) {
    auto* c = ctx(handle);
    if (!c || !buf) return;
    void* px = env->GetDirectBufferAddress(buf);
    if (!px || env->GetDirectBufferCapacity(buf) < (jlong)w * h * 4) return;
    if (c->setCursorImage(px, w, h, stride)) c->applyPendingCursor();
}

JNIEXPORT void JNICALL
Java_com_winlator_renderer_DirectScanout_nativeSetCursorPos(
        JNIEnv*, jobject, jlong handle, jint x, jint y, jint hotX, jint hotY, jfloat scale) {
    auto* c = ctx(handle);
    if (!c) return;
    if (c->setCursorPos(x, y, hotX, hotY, scale)) c->applyPendingCursor();
}

JNIEXPORT void JNICALL
Java_com_winlator_renderer_DirectScanout_nativeSetCursorVisible(
        JNIEnv*, jobject, jlong handle, jboolean visible) {
    auto* c = ctx(handle);
    if (!c) return;
    if (c->setCursorVisible(visible)) c->applyPendingCursor();
}

JNIEXPORT void JNICALL
Java_com_winlator_renderer_DirectScanout_nativeHideGame(JNIEnv*, jobject, jlong handle) {
    if (auto* c = ctx(handle)) c->hideGame();
}

JNIEXPORT jboolean JNICALL
Java_com_winlator_renderer_DirectScanout_nativeIsActive(JNIEnv*, jobject, jlong handle) {
    auto* c = ctx(handle);
    return c ? (jboolean)c->isActive() : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_winlator_renderer_DirectScanout_nativeDestroy(JNIEnv*, jobject, jlong handle) {
    auto* c = ctx(handle);
    if (!c) return;
    c->destroy();
    delete c;
}

} // extern "C"

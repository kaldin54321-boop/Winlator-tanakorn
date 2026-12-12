#include <jni.h>
#include <libgen.h>
#include <signal.h>
#include <stdlib.h>
#include <sys/stat.h>

#include "vk_context.h"
#include "vortek_serializer.h"
#include "request_handler.h"
#include "vulkan_helper.h"
#include "jni_utils.h"

#include "adrenotools/driver.h"

// The Vulkan function table is per-VkContext, not global: several contexts
// can be alive at once in one process and they must not share/clobber pointers.
void* vortekLibVulkan = NULL;
bool vortekSerializerCastVkObject = true;

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void* reserved) {
    (void)vm;
    (void)reserved;
    // Pipeline/timeline workers write their results into pipes owned by the
    // guest. Closing the game window ends the guest first by design, so those
    // writes must fail with EPIPE instead of raising SIGPIPE - an unhandled
    // SIGPIPE terminates the Android process that also hosts the X server and
    // the display activity, which looks like the XServer activity being force
    // stopped the moment the game window closes.
    signal(SIGPIPE, SIG_IGN);
    return JNI_VERSION_1_6;
}

static void* openVulkanLibrary(JNIEnv* env, jstring nativeLibraryDir, jstring libvulkanPath) {
    void* libvulkan = NULL;
    const char* wrapperDriverDir = getenv("VORTEK_WRAPPER_DRIVER_DIR");
    const char* wrapperDriverName = getenv("VORTEK_WRAPPER_DRIVER_NAME");
    if (libvulkanPath && wrapperDriverDir && wrapperDriverName) {
        // FristOneRR wrapper mode: the ICD carries its own adrenotools copy and
        // opens the selected PanVK package through these variables, so the
        // wrapper must be dlopen'ed directly instead of through adrenotools.
        const char* nativeLibraryDirC = (*env)->GetStringUTFChars(env, nativeLibraryDir, NULL);
        const char* libvulkanPathC = (*env)->GetStringUTFChars(env, libvulkanPath, NULL);
        println("vortek: requesting FristOneRR wrapper: %s (driver=%s%s)", libvulkanPathC, wrapperDriverDir, wrapperDriverName);
        setenv("ADRENOTOOLS_DRIVER_PATH", wrapperDriverDir, 1);
        setenv("ADRENOTOOLS_DRIVER_NAME", wrapperDriverName, 1);
        setenv("ADRENOTOOLS_HOOKS_PATH", nativeLibraryDirC, 1);
        libvulkan = dlopen(libvulkanPathC, RTLD_NOW | RTLD_LOCAL);
        if (!libvulkan) println("vortek: unable to open wrapper: %s", dlerror());
        (*env)->ReleaseStringUTFChars(env, nativeLibraryDir, nativeLibraryDirC);
        (*env)->ReleaseStringUTFChars(env, libvulkanPath, libvulkanPathC);
        return libvulkan;
    }

    if (libvulkanPath) {
        const char* nativeLibraryDirC = (*env)->GetStringUTFChars(env, nativeLibraryDir, NULL);
        const char* libvulkanPathC = (*env)->GetStringUTFChars(env, libvulkanPath, NULL);
        println("vortek: requesting custom vulkan driver: %s", libvulkanPathC);

        char pathCopy1[PATH_MAX] = {0};
        char pathCopy2[PATH_MAX] = {0};
        strncpy(pathCopy1, libvulkanPathC, PATH_MAX - 1);
        strncpy(pathCopy2, libvulkanPathC, PATH_MAX - 1);

        const char* libvulkanName = basename(pathCopy1);

        char libvulkanDir[PATH_MAX] = {0};
        strcpy(libvulkanDir, dirname(pathCopy2));
        strcat(libvulkanDir, "/");

        char* tmpDir;
        asprintf(&tmpDir, "%s%s", libvulkanDir, "tmp");
        mkdir(tmpDir, S_IRWXU | S_IRWXG);

        libvulkan = adrenotools_open_libvulkan(RTLD_NOW | RTLD_LOCAL, ADRENOTOOLS_DRIVER_CUSTOM, tmpDir, nativeLibraryDirC, libvulkanDir, libvulkanName, NULL, NULL);
        println("vortek: custom driver hook installed for dir=%s name=%s (loader=%p; per-driver fallback to system, if any, is logged by hook_impl)",
            libvulkanDir, libvulkanName, libvulkan);

        if (tmpDir) free(tmpDir);
        (*env)->ReleaseStringUTFChars(env, nativeLibraryDir, nativeLibraryDirC);
        (*env)->ReleaseStringUTFChars(env, libvulkanPath, libvulkanPathC);
    }
    else libvulkan = dlopen(LIBVULKAN_PATH, RTLD_NOW | RTLD_LOCAL);

    if (!libvulkan) println("vortek: unable to open libvulkan: %s", dlerror());
    else println("vortek: libvulkan handle acquired (%s driver)", libvulkanPath ? "custom" : "system");
    return libvulkan;
}

JNIEXPORT jlong JNICALL
Java_com_winlator_xenvironment_components_VortekRendererComponent_createVkContext(JNIEnv *env,
                                                                                  jobject obj,
                                                                                  jint clientFd,
                                                                                  jobject options) {
    VkContext* context = createVkContext(env, obj, clientFd, options);
    return context ? (jlong)context : 0;
}

JNIEXPORT void JNICALL
Java_com_winlator_xenvironment_components_VortekRendererComponent_destroyVkContext(JNIEnv *env,
                                                                                   jobject obj,
                                                                                   jlong contextPtr) {
    destroyVkContext(env, (VkContext*)contextPtr);
}

JNIEXPORT void JNICALL
Java_com_winlator_xenvironment_components_VortekRendererComponent_initVulkanWrapper(JNIEnv *env,
                                                                                    jobject obj,
                                                                                    jstring nativeLibraryDir,
                                                                                    jstring libvulkanPath) {
    vortekLibVulkan = openVulkanLibrary(env, nativeLibraryDir, libvulkanPath);
}

JNIEXPORT jboolean JNICALL
Java_com_winlator_xenvironment_components_VortekRendererComponent_handleExtraDataRequest(JNIEnv *env,
                                                                                         jobject obj,
                                                                                         jlong contextPtr,
                                                                                         int requestId,
                                                                                         int requestLength) {
    return handleExtraDataRequest((VkContext*)contextPtr, requestId, requestLength);
}
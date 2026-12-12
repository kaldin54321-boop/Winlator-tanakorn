#include <jni.h>
#include <sched.h>

// android.system.Os does not expose sched_setaffinity to apps, so the CPU
// performance modes need this thin bridge to pin guest processes and threads.

extern "C" JNIEXPORT jboolean JNICALL
Java_com_winlator_core_CpuAffinity_nativeSetAffinity(JNIEnv* env, jclass clazz, jint pid, jintArray cpus) {
    if (cpus == nullptr) return JNI_FALSE;

    jsize length = env->GetArrayLength(cpus);
    if (length <= 0) return JNI_FALSE;

    jint* values = env->GetIntArrayElements(cpus, nullptr);
    if (values == nullptr) return JNI_FALSE;

    cpu_set_t set;
    CPU_ZERO(&set);

    bool valid = true;
    for (jsize i = 0; i < length; i++) {
        jint cpu = values[i];
        if (cpu < 0 || cpu >= CPU_SETSIZE) {
            valid = false;
            break;
        }
        CPU_SET(cpu, &set);
    }
    env->ReleaseIntArrayElements(cpus, values, JNI_ABORT);

    if (!valid) return JNI_FALSE;
    return sched_setaffinity((pid_t)pid, sizeof(set), &set) == 0 ? JNI_TRUE : JNI_FALSE;
}

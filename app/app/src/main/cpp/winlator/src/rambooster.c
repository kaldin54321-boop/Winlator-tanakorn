#include <jni.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <time.h>
#include <sched.h>
#include <sys/mman.h>
#include <sys/resource.h>
#include <android/log.h>

#define TAG "RamBooster-Native"
#define MB (1024ULL * 1024ULL)

typedef struct {
    void *addr;
    size_t size;
} AllocatedBlock;

typedef struct {
    AllocatedBlock *items;
    size_t count;
    size_t capacity;
} BlockList;

static size_t get_mem_available_bytes(void) {
    FILE *f = fopen("/proc/meminfo", "r");
    if (!f) return 0;

    char line[128];
    size_t availKb = 0;
    while (fgets(line, sizeof(line), f)) {
        if (sscanf(line, "MemAvailable: %zu kB", &availKb) == 1) break;
    }
    fclose(f);
    return availKb * 1024;
}

static int block_list_add(BlockList *list, void *addr, size_t size) {
    if (list->count == list->capacity) {
        size_t newCapacity = list->capacity == 0 ? 16 : list->capacity * 2;
        AllocatedBlock *items = realloc(list->items, newCapacity * sizeof(AllocatedBlock));
        if (!items) return 0;
        list->items = items;
        list->capacity = newCapacity;
    }

    list->items[list->count].addr = addr;
    list->items[list->count].size = size;
    list->count++;
    return 1;
}

/* Fills memory in 64MB chunks, yielding the CPU regularly so the game keeps
 * rendering while the pressure is applied. */
static void apply_pressure(size_t targetBytes, BlockList *blocks, size_t pageSize, int chunkSleepMs) {
    size_t allocated = 0;
    size_t chunkSize = 64 * MB;

    while (allocated < targetBytes) {
        size_t toAlloc = (targetBytes - allocated > chunkSize) ? chunkSize : (targetBytes - allocated);
        void *m = mmap(NULL, toAlloc, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);

        if (m == MAP_FAILED) {
            if (chunkSize > MB) {
                chunkSize /= 2;
                continue;
            }
            break;
        }

        volatile char *ptr = (volatile char *)m;
        char seed = (char)(time(NULL) % 255);

        for (size_t offset = 0; offset < toAlloc; offset += pageSize) {
            ptr[offset] = (char)(seed + (offset % 128));
            if (offset % (16 * MB) == 0) sched_yield();
        }

        if (!block_list_add(blocks, m, toAlloc)) {
            munmap(m, toAlloc);
            break;
        }
        allocated += toAlloc;

        useconds_t sleepUs = (chunkSleepMs > 0) ? (useconds_t)(chunkSleepMs * 1000) : 1000;
        usleep(sleepUs);
    }
}

JNIEXPORT jboolean JNICALL
Java_com_winlator_core_RamBooster_pressure(JNIEnv *env, jclass clazz, jlong targetBytes, jint chunkSleepMs, jint holdMs) {
    (void)env;
    (void)clazz;

    size_t totalToAlloc = (size_t)targetBytes;
    if (totalToAlloc == 0) return JNI_TRUE;

    setpriority(PRIO_PROCESS, 0, 19);

    size_t pageSize = (size_t)sysconf(_SC_PAGESIZE);
    if (pageSize == 0) pageSize = 4096;

    BlockList blocks = {0};
    const size_t MIN_SAFE_RUNWAY = 600 * MB;

    __android_log_print(ANDROID_LOG_INFO, TAG, "Wave 1: initial pulse (%zu bytes)", totalToAlloc);
    apply_pressure(totalToAlloc, &blocks, pageSize, chunkSleepMs);

    if (holdMs >= 5000) {
        size_t availNow = get_mem_available_bytes();
        if (availNow > MIN_SAFE_RUNWAY) {
            usleep(800000);
            size_t wave2 = availNow - MIN_SAFE_RUNWAY;
            if (wave2 > 600 * MB) wave2 = 600 * MB;
            if (wave2 > 50 * MB) {
                __android_log_print(ANDROID_LOG_INFO, TAG, "Wave 2: secondary hammer (%zu bytes)", wave2);
                apply_pressure(wave2, &blocks, pageSize, chunkSleepMs);
            }

            availNow = get_mem_available_bytes();
            if (availNow > MIN_SAFE_RUNWAY) {
                usleep(600000);
                size_t wave3 = availNow - MIN_SAFE_RUNWAY;
                if (wave3 > 400 * MB) wave3 = 400 * MB;
                if (wave3 > 50 * MB) {
                    __android_log_print(ANDROID_LOG_INFO, TAG, "Wave 3: final shock (%zu bytes)", wave3);
                    apply_pressure(wave3, &blocks, pageSize, chunkSleepMs);
                }
            }
        }
        else {
            __android_log_print(ANDROID_LOG_WARN, TAG,
                                "Hammer waves throttled: free RAM (%zu MB) below safety runway (600 MB)",
                                availNow / MB);
        }
    }

    if (holdMs > 0) {
        __android_log_print(ANDROID_LOG_INFO, TAG, "Locking physical RAM for %d ms", holdMs);
        usleep((useconds_t)holdMs * 1000);
    }

    size_t totalReleased = 0;
    for (size_t i = 0; i < blocks.count; i++) {
        totalReleased += blocks.items[i].size;
        munmap(blocks.items[i].addr, blocks.items[i].size);
    }
    free(blocks.items);

    __android_log_print(ANDROID_LOG_INFO, TAG, "Booster cycle finished, released %zu bytes", totalReleased);
    return JNI_TRUE;
}

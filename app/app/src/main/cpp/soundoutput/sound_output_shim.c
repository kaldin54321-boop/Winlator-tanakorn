#include <aaudio/AAudio.h>
#include <dlfcn.h>
#include <stdint.h>
#include <stdlib.h>

#define SOUND_OUTPUT_STEREO 0
#define SOUND_OUTPUT_MONO 1
#define SOUND_OUTPUT_LEFT 2
#define SOUND_OUTPUT_RIGHT 3

typedef void (*SetDataCallbackFunc)(AAudioStreamBuilder*, AAudioStream_dataCallback, void*);

struct CallbackContext {
    AAudioStream_dataCallback callback;
    void* userData;
};

static SetDataCallbackFunc realSetDataCallback = NULL;
static int soundOutput = -1;

static int getSoundOutput() {
    if (soundOutput < 0) {
        const char* value = getenv("WINLATOR_SOUND_OUTPUT");
        soundOutput = value != NULL ? atoi(value) : SOUND_OUTPUT_STEREO;
        if (soundOutput < SOUND_OUTPUT_STEREO || soundOutput > SOUND_OUTPUT_RIGHT)
            soundOutput = SOUND_OUTPUT_STEREO;
    }
    return soundOutput;
}

static void applySoundOutput(AAudioStream* stream, void* audioData, int32_t numFrames) {
    int mode = getSoundOutput();
    if (mode == SOUND_OUTPUT_STEREO || AAudioStream_getChannelCount(stream) != 2) return;

    aaudio_format_t format = AAudioStream_getFormat(stream);
    int32_t sampleCount = numFrames * 2;

    if (format == AAUDIO_FORMAT_PCM_I16) {
        int16_t* samples = (int16_t*)audioData;
        for (int32_t i = 0; i < sampleCount; i += 2) {
            int16_t left = samples[i];
            int16_t right = samples[i + 1];
            int16_t value = mode == SOUND_OUTPUT_MONO ? (int16_t)(((int32_t)left + right) / 2) :
                (mode == SOUND_OUTPUT_LEFT ? left : right);
            samples[i] = value;
            samples[i + 1] = value;
        }
    }
    else if (format == AAUDIO_FORMAT_PCM_FLOAT) {
        float* samples = (float*)audioData;
        for (int32_t i = 0; i < sampleCount; i += 2) {
            float left = samples[i];
            float right = samples[i + 1];
            float value = mode == SOUND_OUTPUT_MONO ? (left + right) * 0.5f :
                (mode == SOUND_OUTPUT_LEFT ? left : right);
            samples[i] = value;
            samples[i + 1] = value;
        }
    }
}

static aaudio_data_callback_result_t shimCallback(AAudioStream* stream, void* userData, void* audioData, int32_t numFrames) {
    struct CallbackContext* context = (struct CallbackContext*)userData;
    aaudio_data_callback_result_t result = context->callback(stream, context->userData, audioData, numFrames);
    if (result == AAUDIO_CALLBACK_RESULT_CONTINUE) applySoundOutput(stream, audioData, numFrames);
    return result;
}

__attribute__((visibility("default")))
void AAudioStreamBuilder_setDataCallback(AAudioStreamBuilder* builder, AAudioStream_dataCallback callback, void* userData) {
    if (realSetDataCallback == NULL)
        realSetDataCallback = (SetDataCallbackFunc)dlsym(RTLD_NEXT, "AAudioStreamBuilder_setDataCallback");

    if (realSetDataCallback == NULL) return;

    if (callback == NULL || getSoundOutput() == SOUND_OUTPUT_STEREO) {
        realSetDataCallback(builder, callback, userData);
        return;
    }

    struct CallbackContext* context = (struct CallbackContext*)malloc(sizeof(struct CallbackContext));
    if (context == NULL) {
        realSetDataCallback(builder, callback, userData);
        return;
    }

    context->callback = callback;
    context->userData = userData;
    realSetDataCallback(builder, shimCallback, context);
}

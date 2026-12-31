#define _GNU_SOURCE
#include <jni.h>
#include <android/log.h>
#include <sched.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "tinyasr.h"

#define LOG_TAG "TinyASR_JNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

/* Pin calling thread to the phone's biggest CPU cores, as recommended by tinyasr.h */
static int pin_to_big_cores(void) {
    int cap[CPU_SETSIZE];
    int n = 0;
    int max_cap = 0;
    int big = 0;

    for (; n < CPU_SETSIZE; n++) {
        char path[64];
        snprintf(path, sizeof(path), "/sys/devices/system/cpu/cpu%d/cpu_capacity", n);
        FILE *f = fopen(path, "r");
        if (f == NULL) {
            break;
        }
        if (fscanf(f, "%d", &cap[n]) != 1) {
            cap[n] = 0;
        }
        fclose(f);
        if (cap[n] > max_cap) {
            max_cap = cap[n];
        }
    }

    cpu_set_t set;
    CPU_ZERO(&set);
    for (int i = 0; i < n; i++) {
        if (max_cap > 0 && cap[i] * 10 >= max_cap * 9) {
            CPU_SET(i, &set);
            big++;
        }
    }
    if (big > 0) {
        sched_setaffinity(0, sizeof(set), &set);
    }
    return big;
}

static void throw_runtime(JNIEnv *env, const char *msg) {
    jclass cls = (*env)->FindClass(env, "java/lang/RuntimeException");
    if (cls != NULL) {
        (*env)->ThrowNew(env, cls, msg ? msg : "TinyASR native error");
    }
}

JNIEXPORT jint JNICALL
Java_com_tinydictate_app_TinyAsrNative_nativeVersion(JNIEnv *env, jclass clazz) {
    (void)env;
    (void)clazz;
    return (jint)tinyasr_version();
}

JNIEXPORT jint JNICALL
Java_com_tinydictate_app_TinyAsrNative_nativePinToBigCores(JNIEnv *env, jclass clazz) {
    (void)env;
    (void)clazz;
    return (jint)pin_to_big_cores();
}

JNIEXPORT jlong JNICALL
Java_com_tinydictate_app_TinyAsrNative_nativeLoadModel(
    JNIEnv *env,
    jclass clazz,
    jstring jAsrPath,
    jstring jVadPath
) {
    (void)clazz;
    if (jAsrPath == NULL || jVadPath == NULL) {
        throw_runtime(env, "Model path or VAD path is null");
        return 0;
    }

    const char *asr_path = (*env)->GetStringUTFChars(env, jAsrPath, NULL);
    const char *vad_path = (*env)->GetStringUTFChars(env, jVadPath, NULL);
    if (asr_path == NULL || vad_path == NULL) {
        if (asr_path) (*env)->ReleaseStringUTFChars(env, jAsrPath, asr_path);
        if (vad_path) (*env)->ReleaseStringUTFChars(env, jVadPath, vad_path);
        throw_runtime(env, "Out of memory converting path strings");
        return 0;
    }

    char err[512];
    err[0] = '\0';

    tinyasr_models *m = tinyasr_load_file(asr_path, vad_path, err, sizeof(err));

    (*env)->ReleaseStringUTFChars(env, jAsrPath, asr_path);
    (*env)->ReleaseStringUTFChars(env, jVadPath, vad_path);

    if (m == NULL) {
        LOGE("tinyasr_load_file failed: %s", err);
        throw_runtime(env, err[0] ? err : "Failed to load TinyASR model");
        return 0;
    }

    int big = pin_to_big_cores();
    uint32_t threads = (big > 0) ? (uint32_t)big : 2U;
    if (threads > 4U) threads = 4U;
    tinyasr_set_threads(m, threads);

    LOGI("Loaded TinyASR model (v%u, chunk_ms=%u, langs=%u, threads=%u)",
         tinyasr_version(), tinyasr_chunk_ms(m), tinyasr_lang_count(m), threads);

    return (jlong)(intptr_t)m;
}

JNIEXPORT void JNICALL
Java_com_tinydictate_app_TinyAsrNative_nativeFreeModel(JNIEnv *env, jclass clazz, jlong modelPtr) {
    (void)env;
    (void)clazz;
    if (modelPtr != 0) {
        tinyasr_free((tinyasr_models *)(intptr_t)modelPtr);
    }
}

JNIEXPORT jint JNICALL
Java_com_tinydictate_app_TinyAsrNative_nativeChunkMs(JNIEnv *env, jclass clazz, jlong modelPtr) {
    (void)env;
    (void)clazz;
    if (modelPtr == 0) return 0;
    return (jint)tinyasr_chunk_ms((const tinyasr_models *)(intptr_t)modelPtr);
}

JNIEXPORT jlong JNICALL
Java_com_tinydictate_app_TinyAsrNative_nativeSessionNew(
    JNIEnv *env,
    jclass clazz,
    jlong modelPtr,
    jstring jLang,
    jint beam,
    jboolean lowCpu
) {
    (void)clazz;
    if (modelPtr == 0 || jLang == NULL) {
        throw_runtime(env, "Invalid model handle or language");
        return 0;
    }

    const char *lang = (*env)->GetStringUTFChars(env, jLang, NULL);
    if (lang == NULL) {
        throw_runtime(env, "Out of memory converting lang string");
        return 0;
    }

    char err[512];
    err[0] = '\0';

    tinyasr_session *s = tinyasr_session_new(
        (const tinyasr_models *)(intptr_t)modelPtr,
        lang,
        NULL,
        (uint32_t)(beam >= 0 ? beam : 0),
        lowCpu ? 1 : 0,
        err,
        sizeof(err)
    );

    (*env)->ReleaseStringUTFChars(env, jLang, lang);

    if (s == NULL) {
        LOGE("tinyasr_session_new failed: %s", err);
        throw_runtime(env, err[0] ? err : "Failed to create TinyASR session");
        return 0;
    }

    return (jlong)(intptr_t)s;
}

JNIEXPORT jstring JNICALL
Java_com_tinydictate_app_TinyAsrNative_nativeSessionPush(
    JNIEnv *env,
    jclass clazz,
    jlong sessionPtr,
    jfloatArray jPcm,
    jint count
) {
    (void)clazz;
    if (sessionPtr == 0 || jPcm == NULL || count <= 0) {
        return NULL;
    }

    jsize arr_len = (*env)->GetArrayLength(env, jPcm);
    if (count > arr_len) {
        count = arr_len;
    }
    if (count <= 0) {
        return NULL;
    }

    jfloat *pcm = (*env)->GetFloatArrayElements(env, jPcm, NULL);
    if (pcm == NULL) {
        return NULL;
    }

    const char *json = tinyasr_session_push(
        (tinyasr_session *)(intptr_t)sessionPtr,
        pcm,
        (size_t)count
    );

    (*env)->ReleaseFloatArrayElements(env, jPcm, pcm, JNI_ABORT);

    if (json == NULL || json[0] == '\0') {
        return NULL;
    }
    return (*env)->NewStringUTF(env, json);
}

JNIEXPORT jstring JNICALL
Java_com_tinydictate_app_TinyAsrNative_nativeSessionFinish(
    JNIEnv *env,
    jclass clazz,
    jlong sessionPtr
) {
    (void)clazz;
    if (sessionPtr == 0) {
        return NULL;
    }
    const char *json = tinyasr_session_finish((tinyasr_session *)(intptr_t)sessionPtr);
    if (json == NULL || json[0] == '\0') {
        return NULL;
    }
    return (*env)->NewStringUTF(env, json);
}

JNIEXPORT void JNICALL
Java_com_tinydictate_app_TinyAsrNative_nativeSessionFree(
    JNIEnv *env,
    jclass clazz,
    jlong sessionPtr
) {
    (void)env;
    (void)clazz;
    if (sessionPtr != 0) {
        tinyasr_session_free((tinyasr_session *)(intptr_t)sessionPtr);
    }
}

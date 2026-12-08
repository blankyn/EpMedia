#include "Jni_FFmpegCmd.h"
#include "ffmpeg_thread.h"
#include <stdlib.h>
#include <string.h>

/* Each running command owns its JNI reference; no shared callback state. */
typedef struct {
    JavaVM *vm;
    jclass clazz;
    jmethodID executed;
    jmethodID progress;
} JavaCommand;

static JNIEnv *get_env(JavaVM *vm, int *attached) {
    JNIEnv *env = NULL;
    *attached = 0;
    jint result = (*vm)->GetEnv(vm, (void **) &env, JNI_VERSION_1_6);
    if (result == JNI_EDETACHED) {
        if ((*vm)->AttachCurrentThread(vm, (void **) &env, NULL) != JNI_OK) return NULL;
        *attached = 1;
    } else if (result != JNI_OK) {
        return NULL;
    }
    return env;
}

static void clear_callback_exception(JNIEnv *env) {
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionDescribe(env);
        (*env)->ExceptionClear(env);
    }
}

static void command_finished(int result, void *context) {
    JavaCommand *command = context;
    JavaVM *vm = command->vm;
    int attached;
    JNIEnv *env = get_env(vm, &attached);
    if (!env) {
        /* No JNI calls are possible if the VM refuses to attach this thread. */
        free(command);
        return;
    }
    jclass clazz = (*env)->NewLocalRef(env, command->clazz);
    jmethodID executed = command->executed;
    (*env)->DeleteGlobalRef(env, command->clazz);
    free(command);
    if (clazz) {
        (*env)->CallStaticVoidMethod(env, clazz, executed, result);
        clear_callback_exception(env);
        (*env)->DeleteLocalRef(env, clazz);
    }
    if (attached) (*vm)->DetachCurrentThread(vm);
}

void ffmpeg_progress(float progress) {
    JavaCommand *command = ffmpeg_thread_context();
    if (!command) return;
    int attached;
    JNIEnv *env = get_env(command->vm, &attached);
    if (!env) return;
    (*env)->CallStaticVoidMethod(env, command->clazz, command->progress, progress);
    clear_callback_exception(env);
    if (attached) (*command->vm)->DetachCurrentThread(command->vm);
}

JNIEXPORT jint JNICALL Java_Jni_FFmpegCmd_execNative(
        JNIEnv *env, jclass clazz, jint argc, jobjectArray arguments) {
    if (!arguments || argc <= 0 || (*env)->GetArrayLength(env, arguments) != argc) return -1;
    JavaCommand *command = calloc(1, sizeof(*command));
    char **argv = calloc((size_t) argc + 1, sizeof(*argv));
    if (!command || !argv) {
        free(command);
        free(argv);
        return -1;
    }
    if ((*env)->GetJavaVM(env, &command->vm) != JNI_OK) goto failure;
    command->clazz = (*env)->NewGlobalRef(env, clazz);
    if (!command->clazz) goto failure;
    command->executed = (*env)->GetStaticMethodID(env, clazz, "onExecuted", "(I)V");
    if (!command->executed) goto failure;
    command->progress = (*env)->GetStaticMethodID(env, clazz, "onProgress", "(F)V");
    if (!command->progress) goto failure;
    for (int i = 0; i < argc; ++i) {
        jstring argument = (*env)->GetObjectArrayElement(env, arguments, i);
        if (!argument) goto failure;
        const char *utf = (*env)->GetStringUTFChars(env, argument, NULL);
        if (!utf) {
            (*env)->DeleteLocalRef(env, argument);
            goto failure;
        }
        argv[i] = strdup(utf);
        (*env)->ReleaseStringUTFChars(env, argument, utf);
        (*env)->DeleteLocalRef(env, argument);
        if (!argv[i]) goto failure;
    }
    if (ffmpeg_thread_run_cmd(argc, argv, command_finished, command) == 0) return 0;
failure:
    for (int i = 0; i < argc; ++i) free(argv[i]);
    free(argv);
    if (command->clazz) (*env)->DeleteGlobalRef(env, command->clazz);
    free(command);
    return -1;
}

JNIEXPORT void JNICALL Java_Jni_FFmpegCmd_exitNative(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    ffmpeg_thread_cancel();
}

/* JNI bridge declarations for Jni.FFmpegCmd. */
#include <jni.h>
/* Header for class Jni_FFmpegCmd */

#ifndef _Included_Jni_FFmpegCmd
#define _Included_Jni_FFmpegCmd
#ifdef __cplusplus
extern "C" {
#endif
/*
 * Class:     Jni_FFmpegCmd
 * Method:    execNative
 * Signature: (I[Ljava/lang/String;)I
 */
JNIEXPORT jint JNICALL Java_Jni_FFmpegCmd_execNative
  (JNIEnv *, jclass, jint, jobjectArray);

JNIEXPORT void JNICALL Java_Jni_FFmpegCmd_exitNative
  (JNIEnv *, jclass);

JNIEXPORT jlong JNICALL Java_Jni_FFmpegCmd_probeVideoTimelineDurationNative
  (JNIEnv *, jclass, jstring);

#ifdef __cplusplus
}
#endif
#endif

void ffmpeg_progress(float progress);

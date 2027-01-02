#include <jni.h>
#include "_cgo_export.h"

#define METHOD(name) Java_com_newoether_agora_util_TailcatNative_##name
JNIEXPORT jint JNICALL METHOD(dial)(JNIEnv *env, jobject obj, jstring addr, jint port, jbyteArray nonce) {
    if ((*env)->GetArrayLength(env, nonce) != 32) return 0;
    char key[32];
    (*env)->GetByteArrayRegion(env, nonce, 0, 32, (jbyte*) key);
    const char *text = (*env)->GetStringUTFChars(env, addr, NULL);
    if (!text) return 0;
    int result = AgoraDial((char*)text, port, key);
    (*env)->ReleaseStringUTFChars(env, addr, text);
    return result;
}
JNIEXPORT jint JNICALL METHOD(path)(JNIEnv *env, jobject obj, jstring addr, jint port) {
    const char *text = (*env)->GetStringUTFChars(env, addr, NULL);
    if (!text) return 0;
    int result = AgoraPath((char*)text, port);
    (*env)->ReleaseStringUTFChars(env, addr, text);
    return result;
}

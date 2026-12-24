// The I2C calls behind NativeI2cCalls, for the Apple MFi authentication chip. A failure returns -errno; no call retries.
// The I2C access follows LIVI (https://github.com/f-io/LIVI), crate iap2-mfi, GPL-3.0-or-later.
#include <errno.h>
#include <fcntl.h>
#include <jni.h>
#include <sys/ioctl.h>
#include <unistd.h>

#define I2C_SLAVE_REQUEST 0x0703

#define NAME(method) Java_com_andrerinas_openheadunit_connection_carplaynative_NativeI2cCalls_##method

JNIEXPORT jint JNICALL NAME(nativeOpen)(JNIEnv *env, jclass clazz, jstring path) {
    const char *text = (*env)->GetStringUTFChars(env, path, NULL);
    if (!text) return -ENOMEM;
    int fd = open(text, O_RDWR | O_CLOEXEC);
    int result = fd < 0 ? -errno : fd;
    (*env)->ReleaseStringUTFChars(env, path, text);
    return result;
}

// Never I2C_SLAVE_FORCE: an address a kernel driver holds stays with it.
JNIEXPORT jint JNICALL NAME(nativeSelect)(JNIEnv *env, jclass clazz, jint fd, jint address) {
    return ioctl(fd, I2C_SLAVE_REQUEST, address) < 0 ? -errno : 0;
}

JNIEXPORT jint JNICALL NAME(nativeRead)(JNIEnv *env, jclass clazz, jint fd, jbyteArray buffer) {
    jsize length = (*env)->GetArrayLength(env, buffer);
    jbyte *bytes = (*env)->GetByteArrayElements(env, buffer, NULL);
    if (!bytes) return -ENOMEM;
    ssize_t count = read(fd, bytes, (size_t)length);
    int result = count < 0 ? -errno : (int)count;
    (*env)->ReleaseByteArrayElements(env, buffer, bytes, 0);
    return result;
}

JNIEXPORT jint JNICALL NAME(nativeWrite)(JNIEnv *env, jclass clazz, jint fd, jbyteArray buffer) {
    jsize length = (*env)->GetArrayLength(env, buffer);
    jbyte *bytes = (*env)->GetByteArrayElements(env, buffer, NULL);
    if (!bytes) return -ENOMEM;
    ssize_t count = write(fd, bytes, (size_t)length);
    int result = count < 0 ? -errno : (int)count;
    (*env)->ReleaseByteArrayElements(env, buffer, bytes, JNI_ABORT);
    return result;
}

JNIEXPORT void JNICALL NAME(nativeClose)(JNIEnv *env, jclass clazz, jint fd) {
    close(fd);
}

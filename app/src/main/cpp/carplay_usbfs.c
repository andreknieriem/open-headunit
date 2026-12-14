// The iPhone USB calls Android lacks below API 21 (set configuration, set alternate setting), on the
// UsbDeviceConnection fd through the bundled libusb. The detach-and-retry on BUSY follows coorlay
// (https://github.com/otnep/coorlay, GPL-3.0) legacy_usb.c: old kernels refuse while a driver holds an interface.
#include <jni.h>
#include <stdlib.h>
#include <android/log.h>
#include "libusb.h"

#define LOG_TAG "CarPlayUsbFs"
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define MAX_INTERFACES 32

typedef struct {
    libusb_context *ctx;
    libusb_device_handle *handle;
} usbfs_t;

static usbfs_t *from(jlong ptr) { return (usbfs_t *)(intptr_t)ptr; }

JNIEXPORT jlong JNICALL
Java_com_andrerinas_openheadunit_connection_carplaynative_usb_LibusbIphoneHandle_nativeOpen(JNIEnv *env, jclass cls, jint fd) {
    usbfs_t *u = calloc(1, sizeof(usbfs_t));
    if (!u) return 0;
    libusb_set_option(NULL, LIBUSB_OPTION_NO_DEVICE_DISCOVERY);
    int r = libusb_init(&u->ctx);
    if (r < 0) {
        LOGW("libusb_init failed: %d", r);
        free(u);
        return 0;
    }
    r = libusb_wrap_sys_device(u->ctx, (intptr_t)fd, &u->handle);
    if (r < 0) {
        LOGW("libusb_wrap_sys_device failed: %d", r);
        libusb_exit(u->ctx);
        free(u);
        return 0;
    }
    return (jlong)(intptr_t)u;
}

JNIEXPORT jint JNICALL
Java_com_andrerinas_openheadunit_connection_carplaynative_usb_LibusbIphoneHandle_nativeSetConfiguration(JNIEnv *env, jclass cls, jlong ptr, jint value) {
    usbfs_t *u = from(ptr);
    if (!u) return LIBUSB_ERROR_INVALID_PARAM;
    int r = libusb_set_configuration(u->handle, value);
    if (r == LIBUSB_ERROR_BUSY) {
        int detached[MAX_INTERFACES] = {0};
        for (int i = 0; i < MAX_INTERFACES; i++) detached[i] = libusb_detach_kernel_driver(u->handle, i) == 0;
        r = libusb_set_configuration(u->handle, value);
        // Still refused: give the drivers back, so the iPhone keeps charging and tethering as before.
        if (r < 0) for (int i = 0; i < MAX_INTERFACES; i++) if (detached[i]) libusb_attach_kernel_driver(u->handle, i);
    }
    return r;
}

JNIEXPORT jint JNICALL
Java_com_andrerinas_openheadunit_connection_carplaynative_usb_LibusbIphoneHandle_nativeClaim(JNIEnv *env, jclass cls, jlong ptr, jint number) {
    usbfs_t *u = from(ptr);
    if (!u) return LIBUSB_ERROR_INVALID_PARAM;
    int r = libusb_claim_interface(u->handle, number);
    if (r == LIBUSB_ERROR_BUSY) {
        libusb_detach_kernel_driver(u->handle, number);
        r = libusb_claim_interface(u->handle, number);
    }
    return r;
}

JNIEXPORT jint JNICALL
Java_com_andrerinas_openheadunit_connection_carplaynative_usb_LibusbIphoneHandle_nativeRelease(JNIEnv *env, jclass cls, jlong ptr, jint number) {
    usbfs_t *u = from(ptr);
    return u ? libusb_release_interface(u->handle, number) : LIBUSB_ERROR_INVALID_PARAM;
}

JNIEXPORT jint JNICALL
Java_com_andrerinas_openheadunit_connection_carplaynative_usb_LibusbIphoneHandle_nativeSetAlternate(JNIEnv *env, jclass cls, jlong ptr, jint number, jint alternate) {
    usbfs_t *u = from(ptr);
    return u ? libusb_set_interface_alt_setting(u->handle, number, alternate) : LIBUSB_ERROR_INVALID_PARAM;
}

// The framework's bulkTransfer contract: the bytes moved, or -1 when nothing moved (a timeout included).
JNIEXPORT jint JNICALL
Java_com_andrerinas_openheadunit_connection_carplaynative_usb_LibusbIphoneHandle_nativeBulk(JNIEnv *env, jclass cls, jlong ptr, jint endpoint, jbyteArray data, jint length, jint timeout) {
    usbfs_t *u = from(ptr);
    if (!u || length < 0 || length > (*env)->GetArrayLength(env, data)) return -1;
    jbyte *buf = (*env)->GetByteArrayElements(env, data, NULL);
    if (!buf) return -1;
    int transferred = 0;
    int r = libusb_bulk_transfer(u->handle, (unsigned char)endpoint, (unsigned char *)buf, length, &transferred, (unsigned int)timeout);
    // An IN transfer copies back; an OUT one has nothing to return.
    (*env)->ReleaseByteArrayElements(env, data, buf, (endpoint & 0x80) ? 0 : JNI_ABORT);
    if (transferred > 0) return transferred;
    return r == 0 ? 0 : -1;
}

JNIEXPORT void JNICALL
Java_com_andrerinas_openheadunit_connection_carplaynative_usb_LibusbIphoneHandle_nativeClose(JNIEnv *env, jclass cls, jlong ptr) {
    usbfs_t *u = from(ptr);
    if (!u) return;
    // libusb_close leaves the wrapped fd open; the UsbDeviceConnection owns it.
    libusb_close(u->handle);
    libusb_exit(u->ctx);
    free(u);
}

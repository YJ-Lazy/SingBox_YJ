#include <jni.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/if.h>
#include <linux/if_tun.h>
#include <stdio.h>
#include <string.h>
#include <sys/ioctl.h>
#include <unistd.h>

static jint fail(JNIEnv *env, const char *operation, int error) {
    char message[256];
    snprintf(message, sizeof(message), "%s: %s (%d)", operation, strerror(error), error);
    jclass exception = (*env)->FindClass(env, "java/io/IOException");
    if (exception != NULL) (*env)->ThrowNew(env, exception, message);
    return -1;
}

JNIEXPORT jint JNICALL
Java_io_nekohasekai_sfa_bg_RootTunNative_openTun(JNIEnv *env, jobject receiver, jstring name) {
    (void)receiver;
    const char *interface = (*env)->GetStringUTFChars(env, name, NULL);
    if (interface == NULL) return -1;
    struct ifreq request;
    memset(&request, 0, sizeof(request));
    if (strlen(interface) >= IFNAMSIZ) {
        (*env)->ReleaseStringUTFChars(env, name, interface);
        return fail(env, "invalid TUN interface name", EINVAL);
    }
    memcpy(request.ifr_name, interface, strlen(interface) + 1);
    (*env)->ReleaseStringUTFChars(env, name, interface);
    request.ifr_flags = IFF_TUN | IFF_NO_PI | IFF_TUN_EXCL;
    int fd = open("/dev/net/tun", O_RDWR | O_CLOEXEC);
    if (fd < 0 && errno == ENOENT) fd = open("/dev/tun", O_RDWR | O_CLOEXEC);
    if (fd < 0) return fail(env, "open TUN device", errno);
    if (ioctl(fd, TUNSETIFF, &request) < 0) {
        int error = errno;
        close(fd);
        return fail(env, "TUNSETIFF", error);
    }
    return fd;
}

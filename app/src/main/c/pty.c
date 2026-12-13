/*
 * Starts a program on a new pseudo-terminal. Own code, no Termux source.
 *
 *   spawn(argv, env, rows, cols) -> [master fd, child pid]
 *   waitFor(pid)                 -> exit status, or 128 + signal
 *   resize(fd, rows, cols)       -> tells the program its window changed
 */
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <jni.h>
#include <signal.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/wait.h>
#include <termios.h>
#include <unistd.h>
#ifdef __ANDROID__
#include <android/fdsan.h>
#endif

static void throw_io(JNIEnv *env, const char *what) {
    char message[128];
    strlcpy(message, what, sizeof message);
    strlcat(message, ": ", sizeof message);
    strlcat(message, strerror(errno), sizeof message);
    jclass cls = (*env)->FindClass(env, "java/io/IOException");
    if (cls != NULL) (*env)->ThrowNew(env, cls, message);
}

/* Copies a String[] into a NULL-terminated char*[] the child can use after fork. */
static char **copy_strings(JNIEnv *env, jobjectArray array) {
    jsize count = (*env)->GetArrayLength(env, array);
    char **out = calloc((size_t)count + 1, sizeof *out);
    for (jsize i = 0; i < count; i++) {
        jstring item = (jstring)(*env)->GetObjectArrayElement(env, array, i);
        const char *chars = (*env)->GetStringUTFChars(env, item, NULL);
        out[i] = strdup(chars);
        (*env)->ReleaseStringUTFChars(env, item, chars);
        (*env)->DeleteLocalRef(env, item);
    }
    return out;
}

static void free_strings(char **strings) {
    for (char **s = strings; *s != NULL; s++) free(*s);
    free(strings);
}

JNIEXPORT jintArray JNICALL
Java_dev_argos_spike_Pty_spawn(JNIEnv *env, jclass cls, jobjectArray jargv,
                               jobjectArray jenv, jint rows, jint cols) {
    (void)cls;
    int master = open("/dev/ptmx", O_RDWR | O_CLOEXEC);
    if (master < 0) {
        throw_io(env, "open /dev/ptmx");
        return NULL;
    }
    char slave[64];
    if (grantpt(master) != 0 || unlockpt(master) != 0 ||
        ptsname_r(master, slave, sizeof slave) != 0) {
        throw_io(env, "set up the pty");
        close(master);
        return NULL;
    }
    struct winsize size = {.ws_row = (unsigned short)rows, .ws_col = (unsigned short)cols};
    ioctl(master, TIOCSWINSZ, &size);

    char **argv = copy_strings(env, jargv);
    char **envp = copy_strings(env, jenv);

    pid_t pid = fork();
    if (pid == 0) {
        /* Child: only async-signal-safe calls from here to execve. */
        sigset_t none;
        sigemptyset(&none);
        sigprocmask(SIG_SETMASK, &none, NULL);
        setsid();
        int tty = open(slave, O_RDWR);
        if (tty < 0) _exit(126);
        ioctl(tty, TIOCSCTTY, 0);
        dup2(tty, 0);
        dup2(tty, 1);
        dup2(tty, 2);
#ifdef __ANDROID__
        /* The runtime's descriptors are tagged; closing them here is intended. */
        android_fdsan_set_error_level(ANDROID_FDSAN_ERROR_LEVEL_DISABLED);
#endif
        for (int fd = 3; fd < 4096; fd++) close(fd);
        execve(argv[0], argv, envp);
        _exit(127);
    }
    int fork_errno = errno;
    free_strings(argv);
    free_strings(envp);
    if (pid < 0) {
        errno = fork_errno;
        throw_io(env, "fork");
        close(master);
        return NULL;
    }
    jint values[2] = {master, pid};
    jintArray result = (*env)->NewIntArray(env, 2);
    if (result != NULL) (*env)->SetIntArrayRegion(env, result, 0, 2, values);
    return result;
}

JNIEXPORT jint JNICALL
Java_dev_argos_spike_Pty_waitFor(JNIEnv *env, jclass cls, jint pid) {
    (void)env;
    (void)cls;
    int status = 0;
    while (waitpid(pid, &status, 0) < 0) {
        if (errno != EINTR) return -1;
    }
    if (WIFEXITED(status)) return WEXITSTATUS(status);
    if (WIFSIGNALED(status)) return 128 + WTERMSIG(status);
    return -1;
}

JNIEXPORT void JNICALL
Java_dev_argos_spike_Pty_resize(JNIEnv *env, jclass cls, jint fd, jint rows, jint cols) {
    (void)env;
    (void)cls;
    struct winsize size = {.ws_row = (unsigned short)rows, .ws_col = (unsigned short)cols};
    ioctl(fd, TIOCSWINSZ, &size);
}

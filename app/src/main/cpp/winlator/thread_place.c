// The game's threads one by one, for sd888/ThreadPlacer.kt: how much each one ran and waited for a core, and which cores
// it may use. The game's processes belong to this app, so no root. Every call is a few microseconds per thread.
#ifndef _GNU_SOURCE
#define _GNU_SOURCE   // cpu_set_t
#endif
#include <ctype.h>
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <sched.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#define THREADS_MAX 1024

static int read_small(int dir, const char *path, char *buf, size_t size) {
    int fd = openat(dir, path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return -1;
    ssize_t n = read(fd, buf, size - 1);
    close(fd);
    if (n <= 0) return -1;
    buf[n] = 0;
    return (int)n;
}

// Per thread three numbers: id, time it ran and time it was ready but waited for a core, both in ns since it started.
// The kernel's schedstat has both. Without it: the CPU time from stat (steps of 10 ms) and -1 for the wait.
// Returns the number of threads, or -errno.
int read_threads(int pid, int64_t *out, int max) {
    char path[48], buf[512];
    snprintf(path, sizeof(path), "/proc/%d/task", pid);
    DIR *dir = opendir(path);
    if (!dir) return -errno;
    int n = 0;
    struct dirent *e;
    while (n < max && (e = readdir(dir)) != NULL) {
        if (!isdigit((unsigned char)e->d_name[0])) continue;
        long long run = -1, wait = -1;
        snprintf(path, sizeof(path), "%.16s/schedstat", e->d_name);
        if (read_small(dirfd(dir), path, buf, sizeof(buf)) < 0 || sscanf(buf, "%lld %lld", &run, &wait) != 2 || run <= 0) {
            snprintf(path, sizeof(path), "%.16s/stat", e->d_name);
            if (read_small(dirfd(dir), path, buf, sizeof(buf)) < 0) continue;      // it just ended
            char *p = strrchr(buf, ')');    // the name before it may hold anything
            long long user, kernel;
            if (!p || sscanf(p + 1, " %*c %*d %*d %*d %*d %*d %*u %*u %*u %*u %*u %lld %lld", &user, &kernel) != 2) continue;
            long hz = sysconf(_SC_CLK_TCK);
            long long ns = (user + kernel) * (1000000000LL / (hz > 0 ? hz : 100));
            if (run != 0 || ns > 0) { run = ns; wait = -1; }    // schedstat may exist and count nothing
        }
        out[n * 3] = atoi(e->d_name);
        out[n * 3 + 1] = run;
        out[n * 3 + 2] = wait;
        n++;
    }
    closedir(dir);
    return n;
}

// Gives thread tids[i] the cores in masks[i]. Threads that have them already are left alone. Returns how many were
// moved, or -errno when every move that was needed failed (a thread that just ended doesn't count).
int place_threads(const int *tids, const int *masks, int n) {
    int moved = 0, err = 0;
    for (int i = 0; i < n; i++) {
        cpu_set_t want, has;
        CPU_ZERO(&want);
        CPU_ZERO(&has);
        for (int c = 0; c < 31; c++) if (masks[i] & (1 << c)) CPU_SET(c, &want);
        if (CPU_COUNT(&want) == 0) continue;
        if (sched_getaffinity(tids[i], sizeof(has), &has) == 0 && CPU_EQUAL(&want, &has)) continue;
        if (sched_setaffinity(tids[i], sizeof(want), &want) == 0) moved++;
        else if (errno != ESRCH) err = errno;
    }
    return moved == 0 && err ? -err : moved;
}

#ifndef THREAD_PLACE_NO_JNI
#include <jni.h>

JNIEXPORT jlongArray JNICALL Java_com_winlator_star_sd888_ThreadControl_nativeRead(JNIEnv *env, jclass cls, jint pid) {
    (void) cls;
    int64_t *v = malloc(THREADS_MAX * 3 * sizeof(int64_t));
    if (!v) return NULL;
    int n = read_threads(pid, v, THREADS_MAX);
    jlongArray out = n < 0 ? NULL : (*env)->NewLongArray(env, n * 3);
    if (out) (*env)->SetLongArrayRegion(env, out, 0, n * 3, (const jlong *)v);
    free(v);
    return out;
}

JNIEXPORT jint JNICALL Java_com_winlator_star_sd888_ThreadControl_nativePlace(JNIEnv *env, jclass cls, jintArray tids, jintArray masks) {
    (void) cls;
    jsize n = (*env)->GetArrayLength(env, tids);
    if ((*env)->GetArrayLength(env, masks) != n) return -EINVAL;
    jint *t = (*env)->GetIntArrayElements(env, tids, NULL);
    jint *m = (*env)->GetIntArrayElements(env, masks, NULL);
    int r = t && m ? place_threads(t, m, n) : -ENOMEM;
    if (t) (*env)->ReleaseIntArrayElements(env, tids, t, JNI_ABORT);
    if (m) (*env)->ReleaseIntArrayElements(env, masks, m, JNI_ABORT);
    return r;
}
#endif

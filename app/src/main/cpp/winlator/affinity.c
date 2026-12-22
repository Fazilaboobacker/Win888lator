// Pins every thread of one of the app's own processes to a set of cores: what `taskset -a -p` does, without starting a
// program for it. Forking the app for each change cost 10 ms or more of CPU, on the UI thread in the drift checker.
#ifndef _GNU_SOURCE
#define _GNU_SOURCE   // cpu_set_t
#endif
#include <jni.h>
#include <ctype.h>
#include <dirent.h>
#include <errno.h>
#include <sched.h>
#include <stdio.h>
#include <stdlib.h>

// Threads moved, or -errno when none could be. A thread started during the walk has its creator's cores, and the
// creator may not have been moved yet, so the walk repeats until it finds as many threads as the one before.
int set_process_affinity(int pid, unsigned int mask) {
    char path[32];
    snprintf(path, sizeof(path), "/proc/%d/task", pid);
    cpu_set_t set;
    CPU_ZERO(&set);
    for (int i = 0; i < 32; i++) if (mask & (1u << i)) CPU_SET(i, &set);

    int moved = 0, err = ESRCH, before = -1;
    for (int pass = 0; pass < 4; pass++) {
        DIR *dir = opendir(path);
        if (!dir) return moved > 0 ? moved : -errno;
        int found = 0;
        moved = 0;
        struct dirent *e;
        while ((e = readdir(dir)) != NULL) {
            if (!isdigit((unsigned char)e->d_name[0])) continue;
            found++;
            if (sched_setaffinity((pid_t)atoi(e->d_name), sizeof(set), &set) == 0) moved++;
            else err = errno;
        }
        closedir(dir);
        if (found == before) break;
        before = found;
    }
    return moved > 0 ? moved : -err;
}

JNIEXPORT jint JNICALL
Java_com_winlator_star_core_ProcessHelper_nativeSetAffinity(JNIEnv *env, jclass clazz, jint pid, jint mask) {
    (void) env;
    (void) clazz;
    return set_process_affinity(pid, (unsigned int)mask);
}

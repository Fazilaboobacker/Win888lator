// Holds an Adreno GPU at its lowest clock without root, for sd888/GpuSaver.kt.
//
// Any kgsl context may ask for the lowest power level (KGSL_PROP_PWR_CONSTRAINT with PWR_MIN). The kernel applies it to
// the whole GPU when that context submits work and drops it CONFIG_QCOM_KGSL_IDLE_TIMEOUT (80 ms) after its last
// submission. So a thread here submits a few NOPs every 40 ms while the saver is on.
//
// It can't get stuck: when the thread stops, the app dies or the file is closed, the request runs out by itself. The
// kernel's thermal limits stay in force either way, because the request only picks a level inside them.
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <time.h>
#include <unistd.h>

#include "../adrenotools/src/hook/kgsl.h"

#ifndef SAVER_PERIOD_NS
#define SAVER_PERIOD_NS 40000000L
#endif
#define SAVER_NOPS 4
// CP_NOP with one unused word after it: type 7, opcode 0x10, count 1. Neither needs its parity bit (checked in
// sd888tests/sd888_native_test.c with the rule from kgsl_clock.c).
#define CP_NOP_1 0x70100001u

struct saver {
    int fd;
    unsigned context;
    struct kgsl_gpumem_alloc_id ib;
    uint32_t *map;
    pthread_t thread;
    int thread_on;
    atomic_int run;
    atomic_int error;       // the first submission that failed, as -errno
    atomic_uint submits;
};

static int saver_constraint(struct saver *s, unsigned type) {
    struct kgsl_device_constraint_pwrlevel level = {.level = KGSL_CONSTRAINT_PWR_MIN};
    struct kgsl_device_constraint c = {.type = type, .context_id = s->context};
    if (type == KGSL_CONSTRAINT_PWRLEVEL) {
        c.data = &level;
        c.size = sizeof(level);
    }
    struct kgsl_device_getproperty prop = {.type = KGSL_PROP_PWR_CONSTRAINT, .value = &c, .sizebytes = sizeof(c)};
    return ioctl(s->fd, IOCTL_KGSL_SETPROPERTY, &prop) ? -errno : 0;
}

static void *saver_loop(void *arg) {
    struct saver *s = arg;
    const struct timespec gap = {0, SAVER_PERIOD_NS};
    unsigned last = 0;
    while (atomic_load(&s->run)) {
        // Never more than one of these in the queue: behind a GPU that is this busy the request should run out.
        int pending = 0;
        if (last) {
            struct kgsl_cmdstream_readtimestamp_ctxtid done = {.context_id = s->context, .type = KGSL_TIMESTAMP_RETIRED};
            pending = ioctl(s->fd, IOCTL_KGSL_CMDSTREAM_READTIMESTAMP_CTXTID, &done) == 0 && (int)(done.timestamp - last) < 0;
        }
        if (!pending) {
            struct kgsl_command_object cmd = {.gpuaddr = s->ib.gpuaddr, .size = SAVER_NOPS * 2 * sizeof(uint32_t), .flags = KGSL_CMDLIST_IB};
            struct kgsl_gpu_command submit = {
                .cmdlist = (uint64_t)(uintptr_t)&cmd, .cmdsize = sizeof(cmd), .numcmds = 1, .context_id = s->context,
            };
            if (ioctl(s->fd, IOCTL_KGSL_GPU_COMMAND, &submit)) {
                atomic_store(&s->error, -errno);
                break;
            }
            last = submit.timestamp;
            atomic_fetch_add(&s->submits, 1);
        }
        nanosleep(&gap, NULL);
    }
    return NULL;
}

static void saver_stop(struct saver *s) {
    if (!s->thread_on) return;
    atomic_store(&s->run, 0);
    pthread_join(s->thread, NULL);
    s->thread_on = 0;
    saver_constraint(s, KGSL_CONSTRAINT_NONE);      // ends it now, not in 80 ms
}

static int saver_start(struct saver *s) {
    if (s->thread_on) return atomic_load(&s->error);
    int e = saver_constraint(s, KGSL_CONSTRAINT_PWRLEVEL);
    if (e) return e;
    atomic_store(&s->error, 0);
    atomic_store(&s->run, 1);
    if ((e = pthread_create(&s->thread, NULL, saver_loop, s))) {
        atomic_store(&s->run, 0);
        saver_constraint(s, KGSL_CONSTRAINT_NONE);
        return -e;
    }
    s->thread_on = 1;
    return 0;
}

static void saver_close(struct saver *s) {
    if (!s) return;
    saver_stop(s);
    if (s->map && s->map != MAP_FAILED) munmap(s->map, s->ib.mmapsize);
    if (s->ib.id) { struct kgsl_gpumem_free_id f = {.id = s->ib.id}; ioctl(s->fd, IOCTL_KGSL_GPUMEM_FREE_ID, &f); }
    if (s->context) { struct kgsl_drawctxt_destroy d = {.drawctxt_id = s->context}; ioctl(s->fd, IOCTL_KGSL_DRAWCTXT_DESTROY, &d); }
    if (s->fd >= 0) close(s->fd);
    free(s);
}

// Returns 0 or a negative errno; *out is set on success. Nothing is requested yet.
static int saver_open(struct saver **out) {
    struct saver *s = calloc(1, sizeof(*s));
    if (!s) return -ENOMEM;
    s->fd = open("/dev/kgsl-3d0", O_RDWR | O_CLOEXEC);
    if (s->fd < 0) { int e = -errno; saver_close(s); return e; }
    struct kgsl_drawctxt_create ctx = {.flags = KGSL_CONTEXT_NO_GMEM_ALLOC | KGSL_CONTEXT_PREAMBLE | KGSL_CONTEXT_PWR_CONSTRAINT};
    if (ioctl(s->fd, IOCTL_KGSL_DRAWCTXT_CREATE, &ctx)) { int e = -errno; saver_close(s); return e; }
    s->context = ctx.drawctxt_id;
    s->ib.size = 4096;
    if (ioctl(s->fd, IOCTL_KGSL_GPUMEM_ALLOC_ID, &s->ib)) { int e = -errno; s->ib.id = 0; saver_close(s); return e; }
    s->map = mmap(NULL, s->ib.mmapsize, PROT_READ | PROT_WRITE, MAP_SHARED, s->fd, (off_t)s->ib.id << 12);
    if (s->map == MAP_FAILED) { int e = -errno; saver_close(s); return e; }
    for (int i = 0; i < SAVER_NOPS; i++) { s->map[i * 2] = CP_NOP_1; s->map[i * 2 + 1] = 0; }
    *out = s;
    return 0;
}

#ifndef KGSL_SAVER_NO_JNI
#include <jni.h>

// The handle, or 0 with a negative errno in error[0].
JNIEXPORT jlong JNICALL Java_com_winlator_star_sd888_GpuSaverNative_nativeOpen(JNIEnv *env, jclass cls, jintArray error) {
    (void) cls;
    struct saver *s = NULL;
    jint e = saver_open(&s);
    if (e) (*env)->SetIntArrayRegion(env, error, 0, 1, &e);
    return e ? 0 : (jlong)(intptr_t)s;
}

// 0, or a negative errno when the kernel refuses the request or a submission failed.
JNIEXPORT jint JNICALL Java_com_winlator_star_sd888_GpuSaverNative_nativeSet(JNIEnv *env, jclass cls, jlong handle, jboolean on) {
    (void) env; (void) cls;
    struct saver *s = (struct saver *)(intptr_t)handle;
    if (on) return saver_start(s);
    saver_stop(s);
    return 0;
}

// 0 while it works, else the -errno that ended it.
JNIEXPORT jint JNICALL Java_com_winlator_star_sd888_GpuSaverNative_nativeError(JNIEnv *env, jclass cls, jlong handle) {
    (void) env; (void) cls;
    return atomic_load(&((struct saver *)(intptr_t)handle)->error);
}

JNIEXPORT void JNICALL Java_com_winlator_star_sd888_GpuSaverNative_nativeClose(JNIEnv *env, jclass cls, jlong handle) {
    (void) env; (void) cls;
    saver_close((struct saver *)(intptr_t)handle);
}
#endif

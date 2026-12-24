// Host test for winlator/thread_place.c and gpuclock/kgsl_saver.c (Linux, no phone, no GPU):
//   gcc -O2 -Wall -pthread -o t sd888_native_test.c && ./t
// kgsl is replaced by a model of what Sony's 5.4 kernel does with KGSL_PROP_PWR_CONSTRAINT (kgsl_pwrctrl.c): the request
// counts from a submission of the context that made it until 80 ms after its last one.
#define _GNU_SOURCE
#include <assert.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdio.h>
#include <sys/syscall.h>
#include <sys/types.h>
#include <time.h>

static int fake_open(const char *path, int flags, ...);
static int fake_ioctl(int fd, unsigned long req, ...);
#define THREAD_PLACE_NO_JNI
#include "../winlator/thread_place.c"
#define KGSL_SAVER_NO_JNI
#define open fake_open
#define ioctl fake_ioctl
#define __user
#include "../gpuclock/kgsl_saver.c"
#undef open
#undef ioctl

static double now_ms(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec * 1e3 + t.tv_nsec / 1e6; }

static struct { int want, submits, contexts, buffers, stuck, refuse, flags_ok; unsigned stamp; double expires; } gpu;
static int at_lowest(void) { return now_ms() < gpu.expires; }

static int fake_open(const char *path, int flags, ...) {
    (void)path; (void)flags;
    char name[] = "/tmp/kgslXXXXXX";
    int fd = mkstemp(name);
    unlink(name);
    if (ftruncate(fd, 1 << 16)) return -1;
    return fd;
}
static int fake_ioctl(int fd, unsigned long req, ...) {
    va_list a; va_start(a, req); void *arg = va_arg(a, void *); va_end(a);
    (void)fd;
    if (req == IOCTL_KGSL_DRAWCTXT_CREATE) {
        struct kgsl_drawctxt_create *c = arg; c->drawctxt_id = 7; gpu.contexts++;
        gpu.flags_ok = (c->flags & KGSL_CONTEXT_PWR_CONSTRAINT) != 0;
    } else if (req == IOCTL_KGSL_DRAWCTXT_DESTROY) gpu.contexts--;
    else if (req == IOCTL_KGSL_GPUMEM_ALLOC_ID) {
        struct kgsl_gpumem_alloc_id *m = arg; m->id = 3; m->gpuaddr = 0x500000000; m->mmapsize = 4096; gpu.buffers++;
    } else if (req == IOCTL_KGSL_GPUMEM_FREE_ID) gpu.buffers--;
    else if (req == IOCTL_KGSL_SETPROPERTY) {
        struct kgsl_device_getproperty *p = arg; struct kgsl_device_constraint *c = p->value;
        if (gpu.refuse) { errno = EPERM; return -1; }
        assert(p->type == KGSL_PROP_PWR_CONSTRAINT && p->sizebytes == sizeof(*c) && c->context_id == 7);
        if (c->type == KGSL_CONSTRAINT_PWRLEVEL) {
            assert(c->size == sizeof(struct kgsl_device_constraint_pwrlevel));
            gpu.want = ((struct kgsl_device_constraint_pwrlevel *)c->data)->level == KGSL_CONSTRAINT_PWR_MIN;
        } else { gpu.want = 0; gpu.expires = 0; }
    } else if (req == IOCTL_KGSL_CMDSTREAM_READTIMESTAMP_CTXTID) {
        struct kgsl_cmdstream_readtimestamp_ctxtid *r = arg; r->timestamp = gpu.stuck ? gpu.stamp - 1 : gpu.stamp;
    } else if (req == IOCTL_KGSL_GPU_COMMAND) {
        struct kgsl_gpu_command *s = arg; struct kgsl_command_object *o = (void *)(uintptr_t)s->cmdlist;
        assert(s->numcmds == 1 && s->context_id == 7 && o->size == SAVER_NOPS * 8 && (o->flags & KGSL_CMDLIST_IB));
        s->timestamp = ++gpu.stamp; gpu.submits++;
        if (gpu.want) gpu.expires = now_ms() + 80;
    } else assert(!"unknown request");
    return 0;
}
static void nap(int ms) { struct timespec t = {ms / 1000, ms % 1000 * 1000000L}; nanosleep(&t, NULL); }

// The parity rule of the packet header, from kgsl_clock.c.
static unsigned odd(unsigned v) { v ^= v >> 16; v ^= v >> 8; v ^= v >> 4; return (~0x6996u >> (v & 0xf)) & 1u; }

static void test_saver(void) {
    assert(CP_NOP_1 == (0x70000000u | 1 | odd(1) << 15 | 0x10 << 16 | odd(0x10) << 23));
    struct saver *s = NULL;
    assert(saver_open(&s) == 0 && gpu.flags_ok && gpu.submits == 0);
    assert(s->map[0] == CP_NOP_1 && s->map[1] == 0 && s->map[6] == CP_NOP_1);
    assert(saver_start(s) == 0);
    nap(20);
    int held = 0;
    for (int i = 0; i < 100; i++) { held += at_lowest(); nap(5); }
    printf("held at the lowest clock %d%% of the time, %d submissions in 0.5 s\n", held, gpu.submits);
    assert(held >= 98 && gpu.submits <= 16);
    assert(saver_start(s) == 0);                                    // already on
    saver_stop(s);
    assert(!at_lowest());                                           // gone at once
    int before = gpu.submits; nap(120); assert(gpu.submits == before);
    // A GPU too busy to finish the small job: nothing piles up and the request runs out by itself.
    gpu.stuck = 1; assert(saver_start(s) == 0); nap(200);
    assert(gpu.submits == before + 1 && !at_lowest());
    gpu.stuck = 0; saver_close(s);
    assert(gpu.contexts == 0 && gpu.buffers == 0);
    gpu.refuse = 1; s = NULL;
    assert(saver_open(&s) == 0 && saver_start(s) == -EPERM);        // a kernel that says no
    saver_close(s);
    assert(gpu.contexts == 0);
}

static volatile int go = 1;
static int tids[3];
static void *burn(void *a) { tids[(intptr_t)a] = (int)syscall(SYS_gettid); while (go) {} return NULL; }
static void *idle(void *a) { tids[(intptr_t)a] = (int)syscall(SYS_gettid); while (go) nap(5); return NULL; }

static void test_threads(void) {
    pthread_t t[3];
    pthread_create(&t[0], NULL, burn, (void *)0); pthread_create(&t[1], NULL, burn, (void *)1); pthread_create(&t[2], NULL, idle, (void *)2);
    nap(50);
    int pid = getpid();
    int who[3] = {tids[0], tids[1], tids[2]}, one[3] = {1, 1, 2};
    assert(place_threads(who, one, 3) >= 2);                        // two busy threads share core 0
    assert(place_threads(who, one, 3) == 0);                        // nothing to do the second time
    int64_t a[64 * 3], b[64 * 3];
    int n = read_threads(pid, a, 64); assert(n == 4);
    double from = now_ms(); nap(1000);
    assert(read_threads(pid, b, 64) == n);
    double ms = now_ms() - from;
    for (int k = 0; k < 3; k++) for (int i = 0; i < n; i++) if (a[i * 3] == tids[k]) {
        double run = (b[i * 3 + 1] - a[i * 3 + 1]) / ms / 1e4, wait = (b[i * 3 + 2] - a[i * 3 + 2]) / ms / 1e4;
        printf("thread %d: ran %.0f%%, waited for the core %.0f%%\n", k, run, wait);
        if (k < 2) assert(run > 35 && run < 65 && wait > 35 && wait < 65); else assert(run < 10);
    }
    int gone[1] = {1 << 22}, m[1] = {1};
    assert(place_threads(gone, m, 1) == 0);                         // a thread that ended is no error
    int none[1] = {0}; assert(place_threads(who, none, 1) == 0);    // an empty choice is ignored
    assert(read_threads(1 << 22, a, 64) == -ENOENT);
    double t0 = now_ms(); for (int i = 0; i < 1000; i++) read_threads(pid, a, 64);
    printf("reading: %.1f us per thread\n", (now_ms() - t0) / n);
    go = 0; for (int i = 0; i < 3; i++) pthread_join(t[i], NULL);
}

int main(void) { test_saver(); test_threads(); puts("ok"); return 0; }

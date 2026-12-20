/* bpf_diag — read-only tracepoint + perf ring buffer diagnostic.
 *
 * Attaches a BPF_PROG_TYPE_TRACEPOINT program to raw_syscalls:sys_enter on
 * CPU 0. The program reads the current task name with bpf_get_current_task +
 * bpf_probe_read and emits {syscall_id, pid_tgid, comm} with
 * bpf_perf_event_output into a PERF_COUNT_SW_BPF_OUTPUT ring buffer. This
 * process drains the ring and writes a small status file for the manager.
 *
 * The helper is read-only: it never writes kernel memory, never loads a
 * module, and never pins a BPF object. On SIGTERM/SIGINT it disables the
 * tracepoint, closes every fd, unmaps the ring, removes its pidfile, and
 * exits. No kernel object survives the process.
 */
#define _GNU_SOURCE 1
#include "bpf_diag.h"

#include <string.h>
#include <linux/perf_event.h>

void bpf_diag_ring_copy(void *dst, const unsigned char *data, size_t data_size,
                        uint64_t offset, size_t len) {
    if (!dst || !data || data_size == 0 || len == 0) return;
    size_t pos = (size_t)(offset % data_size);
    size_t first = data_size - pos;
    if (first > len) first = len;
    memcpy(dst, data + pos, first);
    if (len > first) memcpy((unsigned char *)dst + first, data, len - first);
}

int bpf_diag_parse_record(const unsigned char *record, size_t len,
                          struct bpf_diag_sample *out) {
    if (!record || !out || len < sizeof(struct perf_event_header)) return 0;
    struct perf_event_header hdr;
    memcpy(&hdr, record, sizeof(hdr));
    if (hdr.type != PERF_RECORD_SAMPLE) return 0;
    if (len < sizeof(hdr) + sizeof(uint32_t) + sizeof(struct bpf_diag_sample)) return 0;
    uint32_t raw_size = 0;
    memcpy(&raw_size, record + sizeof(hdr), sizeof(raw_size));
    if (raw_size < sizeof(struct bpf_diag_sample)) return 0;
    memcpy(out, record + sizeof(hdr) + sizeof(uint32_t), sizeof(*out));
    out->comm[sizeof(out->comm) - 1] = 0;
    return 1;
}

int bpf_diag_drain_ring(const unsigned char *data, size_t data_size,
                        uint64_t *tail, uint64_t head,
                        struct bpf_diag_ring_stats *stats,
                        void (*on_sample)(const struct bpf_diag_sample *, void *),
                        void *ctx) {
    if (!data || !tail || !stats || data_size == 0) return -1;
    if (head < *tail) *tail = head;
    if (head - *tail > data_size) *tail = head - data_size;
    unsigned char record[4096];
    while (*tail < head) {
        struct perf_event_header hdr;
        bpf_diag_ring_copy(&hdr, data, data_size, *tail, sizeof(hdr));
        if (hdr.size < sizeof(hdr) || hdr.size > sizeof(record)) {
            *tail = head;
            break;
        }
        bpf_diag_ring_copy(record, data, data_size, *tail, hdr.size);
        stats->records++;
        struct bpf_diag_sample sample;
        if (bpf_diag_parse_record(record, hdr.size, &sample)) {
            stats->samples++;
            stats->last = sample;
            stats->have_last = 1;
            if (on_sample) on_sample(&sample, ctx);
        }
        *tail += hdr.size;
    }
    return 0;
}

int bpf_diag_comm_matches(const struct bpf_diag_sample *sample, const char *comm) {
    if (!sample || !comm) return 0;
    return strncmp(sample->comm, comm, sizeof(sample->comm)) == 0;
}

#ifndef BPF_DIAG_NO_MAIN

#include <errno.h>
#include <fcntl.h>
#include <linux/bpf.h>
#include <sched.h>
#include <signal.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <sys/prctl.h>
#include <sys/syscall.h>
#include <time.h>
#include <unistd.h>

#ifndef SYS_bpf
#define SYS_bpf 280
#endif
#ifndef PERF_FLAG_FD_CLOEXEC
#define PERF_FLAG_FD_CLOEXEC 8
#endif
#ifndef BPF_F_CURRENT_CPU
#define BPF_F_CURRENT_CPU 0xffffffffULL
#endif

#define TASK_COMM_OFF 0x800
#define BPF_DIAG_COMM "bpf_diag"

#define INSN(op, dst, src, offv, immv) \
    ((struct bpf_insn){.code = (op), .dst_reg = (dst), .src_reg = (src), \
                       .off = (offv), .imm = (immv)})
#define MOV64_IMM(dst, immv) INSN(0xb7, dst, 0, 0, immv)
#define MOV32_IMM(dst, immv) INSN(0xb4, dst, 0, 0, immv)
#define MOV64_REG(dst, src) INSN(0xbf, dst, src, 0, 0)
#define ADD64_IMM(dst, immv) INSN(0x07, dst, 0, 0, immv)
#define LDX_MEM(sz, dst, src, offv) INSN(0x61 | (sz), dst, src, offv, 0)
#define STX_MEM(sz, dst, src, offv) INSN(0x63 | (sz), dst, src, offv, 0)
#define CALL_FN(id) INSN(0x85, 0, 0, 0, id)
#define EXIT_INSN() INSN(0x95, 0, 0, 0, 0)
#define LD_MAP_FD(dst, fd) \
    INSN(0x18, dst, BPF_PSEUDO_MAP_FD, 0, fd), INSN(0, 0, 0, 0, 0)

static volatile sig_atomic_t g_stop;

static void on_signal(int sig) {
    (void)sig;
    g_stop = 1;
}

static int bpf_call(int cmd, union bpf_attr *attr) {
    int fd = (int)syscall(SYS_bpf, cmd, attr, (unsigned int)sizeof(*attr));
    if (fd < 0) return -errno;
    return fd;
}

static long read_int_file(const char *path) {
    char buf[64];
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return -errno;
    ssize_t n = read(fd, buf, sizeof(buf) - 1);
    close(fd);
    if (n <= 0) return -EIO;
    buf[n] = 0;
    return strtol(buf, NULL, 10);
}

static int write_text_file(const char *path, const char *text) {
    if (!path || !*path) return 0;
    int fd = open(path, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0644);
    if (fd < 0) return -1;
    size_t len = strlen(text);
    size_t off = 0;
    while (off < len) {
        ssize_t n = write(fd, text + off, len - off);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) {
            close(fd);
            return -1;
        }
        off += (size_t)n;
    }
    close(fd);
    return 0;
}

static void sanitize_token(const char *in, char *out, size_t cap) {
    if (!out || cap == 0) return;
    size_t o = 0;
    if (in) {
        for (const unsigned char *p = (const unsigned char *)in; *p && o + 1 < cap; p++) {
            unsigned char c = *p;
            if (c <= ' ' || c == '=' || c == 0x7f) c = '_';
            out[o++] = (char)c;
        }
    }
    if (o == 0 && cap > 1) out[o++] = '-';
    out[o] = 0;
}

static void log_printf(FILE *log, const char *fmt, ...) {
    if (!log) return;
    va_list ap;
    va_start(ap, fmt);
    vfprintf(log, fmt, ap);
    va_end(ap);
    fflush(log);
}

static void write_status(const char *path, const char *state, int pid,
                         unsigned long samples, unsigned long matches,
                         int have_last, const struct bpf_diag_sample *last,
                         const char *error) {
    if (!path || !*path) return;
    char comm[32] = "-";
    char err[64] = "-";
    if (have_last && last) sanitize_token(last->comm, comm, sizeof(comm));
    if (error && *error) sanitize_token(error, err, sizeof(err));
    unsigned last_pid = (have_last && last) ? (unsigned)(last->pid_tgid >> 32) : 0;
    unsigned last_tid = (have_last && last) ? (unsigned)(last->pid_tgid & 0xffffffffu) : 0;
    unsigned long long last_syscall = (have_last && last) ? (unsigned long long)last->syscall_id : 0;
    char buf[512];
    int n = snprintf(buf, sizeof(buf),
                     "state=%s pid=%d samples=%lu matches=%lu last_syscall=%llu "
                     "last_pid=%u last_tid=%u last_comm=%s error=%s\n",
                     state, pid, samples, matches, last_syscall, last_pid, last_tid,
                     comm, err);
    if (n > 0) (void)write_text_file(path, buf);
}

static int load_tracepoint_prog(int map_fd, char *log, size_t logsz) {
    struct bpf_insn p[] = {
        /* r6 = ctx */
        MOV64_REG(BPF_REG_6, BPF_REG_1),
        /* r7 = syscall id from tracepoint ctx offset 8 */
        LDX_MEM(BPF_DW, BPF_REG_7, BPF_REG_6, 8),
        /* r8 = current pid/tgid */
        CALL_FN(BPF_FUNC_get_current_pid_tgid),
        MOV64_REG(BPF_REG_8, BPF_REG_0),
        /* r9 = current task_struct pointer */
        CALL_FN(BPF_FUNC_get_current_task),
        MOV64_REG(BPF_REG_9, BPF_REG_0),
        /* sample at r10-32: syscall_id, pid_tgid, comm[16] */
        STX_MEM(BPF_DW, BPF_REG_10, BPF_REG_7, -32),
        STX_MEM(BPF_DW, BPF_REG_10, BPF_REG_8, -24),
        /* probe_read(r10-16, 16, task + TASK_COMM_OFF) */
        MOV64_REG(BPF_REG_1, BPF_REG_10),
        ADD64_IMM(BPF_REG_1, -16),
        MOV64_IMM(BPF_REG_2, 16),
        MOV64_REG(BPF_REG_3, BPF_REG_9),
        ADD64_IMM(BPF_REG_3, TASK_COMM_OFF),
        CALL_FN(BPF_FUNC_probe_read),
        /* perf_event_output(ctx, map, BPF_F_CURRENT_CPU, r10-32, 32) */
        MOV64_REG(BPF_REG_1, BPF_REG_6),
        LD_MAP_FD(BPF_REG_2, map_fd),
        MOV32_IMM(BPF_REG_3, -1), /* 0xffffffff = BPF_F_CURRENT_CPU */
        MOV64_REG(BPF_REG_4, BPF_REG_10),
        ADD64_IMM(BPF_REG_4, -32),
        MOV64_IMM(BPF_REG_5, 32),
        CALL_FN(BPF_FUNC_perf_event_output),
        MOV64_IMM(BPF_REG_0, 0),
        EXIT_INSN(),
    };
    union bpf_attr a;
    memset(&a, 0, sizeof(a));
    memset(log, 0, logsz);
    a.prog_type = BPF_PROG_TYPE_TRACEPOINT;
    a.insn_cnt = (uint32_t)(sizeof(p) / sizeof(p[0]));
    a.insns = (uint64_t)(uintptr_t)p;
    a.license = (uint64_t)(uintptr_t)"GPL";
    a.log_level = 1;
    a.log_buf = (uint64_t)(uintptr_t)log;
    a.log_size = (uint32_t)logsz;
    snprintf(a.prog_name, sizeof(a.prog_name), "bpf_diag");
    return bpf_call(BPF_PROG_LOAD, &a);
}

struct diag_ctx {
    FILE *log;
    unsigned long log_samples;
    unsigned long matches;
    int have_match;
    struct bpf_diag_sample last_match;
};

static void on_sample(const struct bpf_diag_sample *sample, void *arg) {
    struct diag_ctx *ctx = (struct diag_ctx *)arg;
    char comm[32];
    sanitize_token(sample->comm, comm, sizeof(comm));
    unsigned pid = (unsigned)(sample->pid_tgid >> 32);
    unsigned tid = (unsigned)(sample->pid_tgid & 0xffffffffu);
    if (sample->syscall_id == (uint64_t)SYS_getuid &&
        bpf_diag_comm_matches(sample, BPF_DIAG_COMM)) {
        ctx->matches++;
        ctx->last_match = *sample;
        ctx->have_match = 1;
    }
    if (ctx->log && (ctx->log_samples < 8 || ctx->log_samples % 100 == 0)) {
        log_printf(ctx->log,
                   "BPF_DIAG_SAMPLE n=%lu syscall=%llu pid=%u tid=%u comm=%s\n",
                   ctx->log_samples + 1, (unsigned long long)sample->syscall_id,
                   pid, tid, comm);
    }
    ctx->log_samples++;
}

int main(int argc, char **argv) {
    const char *log_path = NULL;
    const char *pid_path = NULL;
    const char *status_path = NULL;
    int duration = 0;
    for (int i = 1; i < argc; i++) {
        if (!strcmp(argv[i], "--log") && i + 1 < argc) log_path = argv[++i];
        else if (!strcmp(argv[i], "--pidfile") && i + 1 < argc) pid_path = argv[++i];
        else if (!strcmp(argv[i], "--status") && i + 1 < argc) status_path = argv[++i];
        else if (!strcmp(argv[i], "--duration") && i + 1 < argc) duration = atoi(argv[++i]);
        else {
            fprintf(stderr,
                    "usage: bpf_diag [--log PATH] [--pidfile PATH] [--status PATH] [--duration SEC]\n");
            return 2;
        }
    }
    if (duration < 0) duration = 0;

    FILE *log = stderr;
    int map_fd = -1, out_fd = -1, tp_fd = -1, prog_fd = -1;
    void *mapping = MAP_FAILED;
    size_t page_size = (size_t)sysconf(_SC_PAGESIZE);
    size_t ring_size = page_size * 9;
    struct bpf_diag_ring_stats stats;
    struct diag_ctx ctx;
    memset(&stats, 0, sizeof(stats));
    memset(&ctx, 0, sizeof(ctx));
    char err[64] = {0};
    char prog_log[32768];
    memset(prog_log, 0, sizeof(prog_log));

    if (log_path) {
        log = fopen(log_path, "a");
        if (!log) {
            log = stderr;
            snprintf(err, sizeof(err), "log_open");
            goto out;
        }
    }
    ctx.log = log;

    struct sigaction sa;
    memset(&sa, 0, sizeof(sa));
    sa.sa_handler = on_signal;
    sigemptyset(&sa.sa_mask);
    sigaction(SIGTERM, &sa, NULL);
    sigaction(SIGINT, &sa, NULL);
    signal(SIGPIPE, SIG_IGN);
    (void)prctl(PR_SET_NAME, BPF_DIAG_COMM, 0, 0, 0);

#define FAIL(tok, ...) do { \
        snprintf(err, sizeof(err), "%s", tok); \
        log_printf(log, "BPF_DIAG_ERROR %s: ", tok); \
        log_printf(log, __VA_ARGS__); \
        log_printf(log, "\n"); \
        goto out; \
    } while (0)

    cpu_set_t set;
    CPU_ZERO(&set);
    CPU_SET(0, &set);
    if (sched_setaffinity(0, sizeof(set), &set) != 0)
        FAIL("affinity", "sched_setaffinity(cpu0) errno=%d", errno);

    long tp_id = read_int_file(
        "/sys/kernel/debug/tracing/events/raw_syscalls/sys_enter/id");
    if (tp_id <= 0)
        FAIL("tracepoint_id", "cannot read raw_syscalls:sys_enter id errno=%d", errno);

    union bpf_attr a;
    memset(&a, 0, sizeof(a));
    a.map_type = BPF_MAP_TYPE_PERF_EVENT_ARRAY;
    a.key_size = 4;
    a.value_size = 4;
    a.max_entries = 8;
    map_fd = bpf_call(BPF_MAP_CREATE, &a);
    if (map_fd < 0) FAIL("map_create", "BPF_MAP_CREATE errno=%d", -map_fd);

    struct perf_event_attr out_pe;
    memset(&out_pe, 0, sizeof(out_pe));
    out_pe.type = PERF_TYPE_SOFTWARE;
    out_pe.size = sizeof(out_pe);
    out_pe.config = PERF_COUNT_SW_BPF_OUTPUT;
    out_pe.sample_period = 1;
    out_pe.sample_type = PERF_SAMPLE_RAW;
    out_pe.wakeup_events = 1;
    out_pe.disabled = 0;
    out_fd = (int)syscall(SYS_perf_event_open, &out_pe, -1, 0, -1,
                          PERF_FLAG_FD_CLOEXEC);
    if (out_fd < 0) FAIL("perf_output", "perf_event_open(BPF_OUTPUT) errno=%d", errno);
    (void)ioctl(out_fd, PERF_EVENT_IOC_RESET, 0);
    if (ioctl(out_fd, PERF_EVENT_IOC_ENABLE, 0) != 0)
        FAIL("output_enable", "PERF_EVENT_IOC_ENABLE errno=%d", errno);

    mapping = mmap(NULL, ring_size, PROT_READ | PROT_WRITE, MAP_SHARED, out_fd, 0);
    if (mapping == MAP_FAILED) FAIL("mmap", "mmap perf ring errno=%d", errno);
    struct perf_event_mmap_page *meta = (struct perf_event_mmap_page *)mapping;
    size_t data_offset = meta->data_offset ? (size_t)meta->data_offset : page_size;
    size_t data_size = meta->data_size ? (size_t)meta->data_size : page_size * 8;
    if (data_size == 0 || data_offset + data_size > ring_size)
        FAIL("ring_geometry", "data_offset=%zu data_size=%zu ring=%zu",
             data_offset, data_size, ring_size);
    unsigned char *data = (unsigned char *)mapping + data_offset;

    uint32_t key = 0;
    uint32_t val = (uint32_t)out_fd;
    memset(&a, 0, sizeof(a));
    a.map_fd = (uint32_t)map_fd;
    a.key = (uint64_t)(uintptr_t)&key;
    a.value = (uint64_t)(uintptr_t)&val;
    a.flags = 0;
    int upd = bpf_call(BPF_MAP_UPDATE_ELEM, &a);
    if (upd != 0) FAIL("map_update", "BPF_MAP_UPDATE_ELEM errno=%d", -upd);

    prog_fd = load_tracepoint_prog(map_fd, prog_log, sizeof(prog_log));
    if (prog_fd < 0) {
        for (char *c = prog_log; *c; c++) {
            if (*c == '\n' || *c == '\r' || *c == '\t') *c = ' ';
        }
        FAIL("prog_load", "BPF_PROG_LOAD errno=%d log=%s", -prog_fd, prog_log);
    }

    struct perf_event_attr tp_pe;
    memset(&tp_pe, 0, sizeof(tp_pe));
    tp_pe.type = PERF_TYPE_TRACEPOINT;
    tp_pe.size = sizeof(tp_pe);
    tp_pe.config = (uint64_t)tp_id;
    tp_pe.sample_period = 1;
    tp_pe.sample_type = PERF_SAMPLE_RAW;
    tp_pe.wakeup_events = 1;
    tp_pe.disabled = 1;
    tp_fd = (int)syscall(SYS_perf_event_open, &tp_pe, -1, 0, -1,
                         PERF_FLAG_FD_CLOEXEC);
    if (tp_fd < 0) FAIL("tracepoint_open", "perf_event_open(tracepoint) errno=%d", errno);
    if (ioctl(tp_fd, PERF_EVENT_IOC_SET_BPF, prog_fd) != 0)
        FAIL("attach", "PERF_EVENT_IOC_SET_BPF errno=%d", errno);
    if (ioctl(tp_fd, PERF_EVENT_IOC_ENABLE, 0) != 0)
        FAIL("enable", "PERF_EVENT_IOC_ENABLE errno=%d", errno);

    write_status(status_path, "running", (int)getpid(), 0, 0, 0, NULL, NULL);
    if (pid_path) {
        char pidbuf[64];
        snprintf(pidbuf, sizeof(pidbuf), "%d\n", (int)getpid());
        if (write_text_file(pid_path, pidbuf) != 0)
            FAIL("pidfile", "cannot write %s errno=%d", pid_path, errno);
    }
    log_printf(log,
               "BPF_DIAG_READY pid=%d tracepoint=raw_syscalls:sys_enter id=%ld cpu=%d\n",
               (int)getpid(), tp_id, sched_getcpu());

    struct timespec start;
    clock_gettime(CLOCK_MONOTONIC, &start);
    while (!g_stop) {
        (void)syscall(SYS_getuid);
        uint64_t head = __atomic_load_n(&meta->data_head, __ATOMIC_ACQUIRE);
        uint64_t tail = meta->data_tail;
        (void)bpf_diag_drain_ring(data, data_size, &tail, head, &stats,
                                  on_sample, &ctx);
        __atomic_store_n(&meta->data_tail, head, __ATOMIC_RELEASE);
        const struct bpf_diag_sample *last =
            ctx.have_match ? &ctx.last_match : (stats.have_last ? &stats.last : NULL);
        write_status(status_path, "running", (int)getpid(), stats.samples,
                     ctx.matches, last != NULL, last, NULL);
        if (duration > 0) {
            struct timespec now;
            clock_gettime(CLOCK_MONOTONIC, &now);
            if (now.tv_sec - start.tv_sec >= duration) break;
        }
        struct timespec pause = {.tv_sec = 0, .tv_nsec = 200000000L};
        nanosleep(&pause, NULL);
    }

out:
    if (tp_fd >= 0) {
        (void)ioctl(tp_fd, PERF_EVENT_IOC_DISABLE, 0);
        close(tp_fd);
    }
    if (prog_fd >= 0) close(prog_fd);
    if (mapping != MAP_FAILED) munmap(mapping, ring_size);
    if (out_fd >= 0) close(out_fd);
    if (map_fd >= 0) close(map_fd);
    if (pid_path) unlink(pid_path);
    const struct bpf_diag_sample *last =
        ctx.have_match ? &ctx.last_match : (stats.have_last ? &stats.last : NULL);
    if (err[0]) {
        write_status(status_path, "error", (int)getpid(), stats.samples,
                     ctx.matches, last != NULL, last, err);
        log_printf(log, "BPF_DIAG_ERROR %s\n", err);
        if (log && log != stderr) fclose(log);
        return 1;
    }
    write_status(status_path, "stopped", (int)getpid(), stats.samples,
                 ctx.matches, last != NULL, last, NULL);
    log_printf(log, "BPF_DIAG_STOPPED samples=%lu matches=%lu\n",
               stats.samples, ctx.matches);
    if (log && log != stderr) fclose(log);
    return 0;
}

#endif /* BPF_DIAG_NO_MAIN */

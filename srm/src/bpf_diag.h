#ifndef SRM_BPF_DIAG_H
#define SRM_BPF_DIAG_H

#include <stddef.h>
#include <stdint.h>

/* One sample emitted by the tracepoint program through perf_event_output. */
struct bpf_diag_sample {
    uint64_t syscall_id;
    uint64_t pid_tgid;
    char comm[16];
};

struct bpf_diag_ring_stats {
    unsigned long records;
    unsigned long samples;
    int have_last;
    struct bpf_diag_sample last;
};

/* Copies len bytes out of a perf ring buffer, handling wrap-around. */
void bpf_diag_ring_copy(void *dst, const unsigned char *data, size_t data_size,
                        uint64_t offset, size_t len);

/* Parses one PERF_RECORD_SAMPLE carrying a PERF_SAMPLE_RAW payload.
 * Returns 1 when the record holds a full bpf_diag_sample, 0 otherwise. */
int bpf_diag_parse_record(const unsigned char *record, size_t len,
                          struct bpf_diag_sample *out);

/* Drains records from tail up to head. Calls on_sample for each parsed sample.
 * Updates *tail to head even when a malformed record ends the scan. */
int bpf_diag_drain_ring(const unsigned char *data, size_t data_size,
                        uint64_t *tail, uint64_t head,
                        struct bpf_diag_ring_stats *stats,
                        void (*on_sample)(const struct bpf_diag_sample *, void *),
                        void *ctx);

/* Compares a task comm field with a NUL-terminated expected name. */
int bpf_diag_comm_matches(const struct bpf_diag_sample *sample, const char *comm);

#endif

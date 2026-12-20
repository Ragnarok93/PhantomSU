/* Host unit tests for the pure parts of the BPF diagnostic helper. */
#include "bpf_diag.h"

#include <linux/perf_event.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>

static int failures;
static int checks;

#define CHECK(cond, what) do { \
    checks++; \
    if (!(cond)) { failures++; printf("FAIL %s:%d %s\n", __FILE__, __LINE__, what); } \
} while (0)

static size_t make_sample_record(unsigned char *buf, size_t cap, uint64_t syscall_id,
                                 uint64_t pid_tgid, const char *comm) {
    if (cap < 48) return 0;
    memset(buf, 0, 48);
    struct perf_event_header hdr = {
        .type = PERF_RECORD_SAMPLE,
        .misc = 0,
        .size = 48,
    };
    memcpy(buf, &hdr, sizeof(hdr));
    uint32_t raw_size = 36; /* 32-byte sample + 4-byte alignment padding */
    memcpy(buf + sizeof(hdr), &raw_size, sizeof(raw_size));
    struct bpf_diag_sample sample;
    memset(&sample, 0, sizeof(sample));
    sample.syscall_id = syscall_id;
    sample.pid_tgid = pid_tgid;
    if (comm) strncpy(sample.comm, comm, sizeof(sample.comm) - 1);
    memcpy(buf + sizeof(hdr) + sizeof(raw_size), &sample, sizeof(sample));
    return 48;
}

static void test_parse_record(void) {
    unsigned char rec[48];
    CHECK(make_sample_record(rec, sizeof(rec), 174, ((uint64_t)1234 << 32) | 1234, "bpf_diag") == 48,
          "fixture record built");
    struct bpf_diag_sample out;
    CHECK(bpf_diag_parse_record(rec, sizeof(rec), &out) == 1, "sample record parsed");
    CHECK(out.syscall_id == 174, "syscall id kept");
    CHECK((unsigned)(out.pid_tgid >> 32) == 1234, "pid kept");
    CHECK((unsigned)(out.pid_tgid & 0xffffffffu) == 1234, "tid kept");
    CHECK(strcmp(out.comm, "bpf_diag") == 0, "comm kept");
    CHECK(bpf_diag_parse_record(rec, 43, &out) == 0, "short record rejected");
    unsigned char bad[48];
    memcpy(bad, rec, sizeof(bad));
    struct perf_event_header hdr;
    memcpy(&hdr, bad, sizeof(hdr));
    hdr.type = PERF_RECORD_MMAP;
    memcpy(bad, &hdr, sizeof(hdr));
    CHECK(bpf_diag_parse_record(bad, sizeof(bad), &out) == 0, "non-sample record rejected");
    memcpy(bad, rec, sizeof(bad));
    uint32_t raw_size = 16;
    memcpy(bad + sizeof(hdr), &raw_size, sizeof(raw_size));
    CHECK(bpf_diag_parse_record(bad, sizeof(bad), &out) == 0, "short raw payload rejected");
}

static void test_ring_copy_wrap(void) {
    const unsigned char ring[8] = {'A', 'B', 'C', 'D', 'E', 'F', 'G', 'H'};
    unsigned char out[4] = {0};
    bpf_diag_ring_copy(out, ring, sizeof(ring), 6, sizeof(out));
    CHECK(memcmp(out, "GHAB", 4) == 0, "ring copy wraps at data_size");
    unsigned char one[1] = {0};
    bpf_diag_ring_copy(one, ring, sizeof(ring), 8, 1);
    CHECK(one[0] == 'A', "ring copy wraps offset modulo data_size");
}

static void count_sample(const struct bpf_diag_sample *sample, void *ctx) {
    (void)sample;
    (*(int *)ctx)++;
}

static void test_ring_drain_wrap(void) {
    unsigned char rec[48];
    make_sample_record(rec, sizeof(rec), 174, ((uint64_t)77 << 32) | 77, "bpf_diag");
    unsigned char ring[64];
    memset(ring, 0, sizeof(ring));
    for (size_t i = 0; i < sizeof(rec); i++) ring[(56 + i) % sizeof(ring)] = rec[i];
    struct bpf_diag_ring_stats stats;
    memset(&stats, 0, sizeof(stats));
    uint64_t tail = 56;
    int callbacks = 0;
    CHECK(bpf_diag_drain_ring(ring, sizeof(ring), &tail, 56 + 48, &stats,
                              count_sample, &callbacks) == 0, "wrapped drain returns 0");
    CHECK(tail == 56 + 48, "tail advances past wrapped record");
    CHECK(stats.records == 1, "one wrapped record counted");
    CHECK(stats.samples == 1, "one wrapped sample parsed");
    CHECK(callbacks == 1, "sample callback called");
    CHECK(stats.have_last && stats.last.syscall_id == 174, "last sample kept");
    CHECK(bpf_diag_comm_matches(&stats.last, "bpf_diag") == 1, "comm matches");
    CHECK(bpf_diag_comm_matches(&stats.last, "other") == 0, "other comm differs");
}

static void test_ring_drain_multiple_and_malformed(void) {
    unsigned char ring[128];
    memset(ring, 0, sizeof(ring));
    make_sample_record(ring, 48, 174, ((uint64_t)1 << 32) | 1, "bpf_diag");
    make_sample_record(ring + 48, 48, 29, ((uint64_t)2 << 32) | 2, "other");
    struct bpf_diag_ring_stats stats;
    memset(&stats, 0, sizeof(stats));
    uint64_t tail = 0;
    int callbacks = 0;
    CHECK(bpf_diag_drain_ring(ring, sizeof(ring), &tail, 96, &stats,
                              count_sample, &callbacks) == 0, "multi drain returns 0");
    CHECK(stats.records == 2 && stats.samples == 2, "two records parsed");
    CHECK(callbacks == 2, "two callbacks");
    CHECK(tail == 96, "tail at head after two records");
    CHECK(stats.last.syscall_id == 29, "last record is the second sample");

    /* A zero-sized header must not loop forever. */
    memset(ring, 0, sizeof(ring));
    struct perf_event_header bad = {.type = PERF_RECORD_SAMPLE, .misc = 0, .size = 0};
    memcpy(ring, &bad, sizeof(bad));
    memset(&stats, 0, sizeof(stats));
    tail = 0;
    CHECK(bpf_diag_drain_ring(ring, sizeof(ring), &tail, 48, &stats,
                              count_sample, &callbacks) == 0, "malformed drain returns 0");
    CHECK(tail == 48, "malformed record advances tail to head");
    CHECK(stats.records == 0 && stats.samples == 0, "malformed record ignored");

    /* A head far ahead of tail is clamped to the ring size. */
    memset(&stats, 0, sizeof(stats));
    tail = 0;
    CHECK(bpf_diag_drain_ring(ring, 64, &tail, 200, &stats, NULL, NULL) == 0,
          "clamped drain returns 0");
    CHECK(tail == 200, "clamped drain ends at head");
}

int main(void) {
    test_parse_record();
    test_ring_copy_wrap();
    test_ring_drain_wrap();
    test_ring_drain_multiple_and_malformed();
    if (failures == 0) printf("test_bpf_diag ok (%d checks)\n", checks);
    else printf("test_bpf_diag FAILED (%d/%d checks)\n", failures, checks);
    return failures ? 1 : 0;
}

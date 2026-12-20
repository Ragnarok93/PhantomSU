/* Host tests for the SELinux staging branch policy and direct CVE write.
 * The channel is acquired by the same selinux_channel_acquire() loop the
 * payload catcher runs; only the open/probe/close operations are faked. */
#include "selinux_stage.h"

#include <stdio.h>
#include <string.h>

static int checks;
static int failures;

static void ok(int cond, const char *what) {
  checks++;
  if (!cond) {
    failures++;
    printf("FAIL %s\n", what);
  }
}

struct mem_map {
  uint8_t *m;
  uintptr_t base;
  size_t size;
};

static int fake_mem_read(void *ctx, uintptr_t addr, void *buf, size_t len) {
  struct mem_map *mm = ctx;
  if (addr < mm->base) return -1;
  size_t off = (size_t)(addr - mm->base);
  if (off + len > mm->size) return -1;
  memcpy(buf, mm->m + off, len);
  return (int)len;
}

struct fake_acq {
  int open_calls;
  int probe_calls;
  int close_calls;
  int fail_first_probe;
  uintptr_t probe_addr;
};

static int acq_open(void *ctx) {
  struct fake_acq *a = ctx;
  a->open_calls++;
  return 7;
}

static ssize_t acq_probe(void *ctx, int fd, uintptr_t addr, const void *buf,
                         size_t len) {
  struct fake_acq *a = ctx;
  (void)fd;
  (void)buf;
  a->probe_calls++;
  a->probe_addr = addr;
  if (a->probe_calls == 1 && a->fail_first_probe) {
    errno = EIO;
    return -1;
  }
  return (ssize_t)len;
}

static int acq_close(void *ctx, int fd) {
  struct fake_acq *a = ctx;
  (void)fd;
  a->close_calls++;
  return 0;
}

struct fake_channel {
  uint8_t value;
  uint8_t written;
  int reads;
  int writes;
  uintptr_t last_addr;
};

static int fake_read(void *ctx, uintptr_t addr, uint8_t *out) {
  struct fake_channel *f = ctx;
  f->reads++;
  f->last_addr = addr;
  *out = f->value;
  return 1;
}

static ssize_t fake_write(void *ctx, uintptr_t addr, const void *buf,
                          size_t len) {
  struct fake_channel *f = ctx;
  f->writes++;
  f->last_addr = addr;
  if (len == 1) {
    f->written = *(const uint8_t *)buf;
    f->value = f->written;
  }
  return (ssize_t)len;
}

static void print_result(const struct selinux_stage_result *res) {
  printf("%s\n", res->line);
}

int main(void) {
  const uintptr_t target = (uintptr_t)0xffffffc0025d5200ULL;
  struct selinux_stage_result res;
  int have_channel = 0;

  ok(selinux_stage_env_requested(NULL) == 0, "unset env is no request");
  ok(selinux_stage_env_requested("0") == 1, "set env is a request");
  ok(selinux_stage_env_opt_in("0") == 0, "zero is not opt-in");
  ok(selinux_stage_env_opt_in("1") == 1, "one is opt-in");
  ok(selinux_stage_env_opt_in("yes") == 0, "only one is opt-in");
  ok(selinux_stage_env_probe(NULL) == 0, "unset env is not a probe");
  ok(selinux_stage_env_probe("1") == 0, "one is not a probe");
  ok(selinux_stage_env_probe("read") == 1, "read is a probe");
  ok(selinux_gate_plan(NULL) == SELINUX_GATE_NONE,
     "unset env plans no gate action");
  ok(selinux_gate_plan("read") == SELINUX_GATE_READ, "read plans a read");
  ok(selinux_gate_plan("1") == SELINUX_GATE_STORE_ZERO,
     "one plans a permissive store");
  ok(selinux_gate_plan("enforce") == SELINUX_GATE_STORE_ONE,
     "enforce plans an enforcing store");
  ok(selinux_gate_plan("same") == SELINUX_GATE_NONE,
     "a removed value plans nothing");
  ok(selinux_gate_plan("yes") == SELINUX_GATE_NONE,
     "unknown value plans nothing");
  ok(selinux_gate_value(SELINUX_GATE_STORE_ZERO, 1) == 0,
     "store zero writes zero");
  ok(selinux_gate_value(SELINUX_GATE_STORE_ONE, 0) == 1,
     "store one writes one");
  ok(selinux_gate_value(SELINUX_GATE_READ, 1) == 1, "read keeps the byte");

  /* Store sequence: permissive first, then the enforcing restore, both as
   * kernel requests.  The read plan never becomes a store. */
  {
    enum selinux_gate_action to_perm = selinux_gate_plan("1");
    enum selinux_gate_action to_enforce = selinux_gate_plan("enforce");
    ok(to_perm == SELINUX_GATE_STORE_ZERO, "sequence step 1 is a store");
    ok(selinux_gate_value(to_perm, 1) == 0,
       "sequence step 1 asks the kernel for 0");
    ok(to_enforce == SELINUX_GATE_STORE_ONE, "sequence step 2 is a store");
    ok(selinux_gate_value(to_enforce, 0) == 1,
       "sequence step 2 asks the kernel for 1");
    ok(selinux_gate_plan("read") == SELINUX_GATE_READ &&
           selinux_gate_value(selinux_gate_plan("read"), 0) == 0,
       "a read plan never becomes a store");
  }

  /* Acquire the channel through the same loop the payload catcher calls.  The
   * first probe fails, so this also exercises the close-and-retry step. */
  {
    struct fake_acq a = {.fail_first_probe = 1};
    struct selinux_channel_ops ops = {&a, acq_open, acq_probe, acq_close};
    struct selinux_channel_holder acq;
    uint64_t zero8 = 0;
    selinux_channel_capture(&acq, &ops, target, &zero8, sizeof(zero8), 2, 0,
                            NULL);
    printf("stage-selinux-channel fd=%d attempts=%llu open_errno=%d probe=%zd "
           "probe_errno=%d ok=%d closes=%d\n",
           acq.control_fd, (unsigned long long)acq.attempts, acq.open_errno,
           acq.probe, acq.probe_errno, acq.ok, a.close_calls);
    ok(acq.ok == 1, "channel acquisition succeeds");
    ok(acq.attempts == 2, "channel acquisition retries once");
    ok(acq.control_fd == 7, "channel acquisition returns the opened fd");
    ok(acq.probe == (ssize_t)sizeof(zero8), "channel probe matches the write");
    ok(a.probe_calls == 2, "channel probe ran twice");
    ok(a.close_calls == 1, "failed probe closed the fd");
    ok(a.probe_addr == target, "channel probes the requested address");
    ok(acq.ok && acq.control_fd >= 0, "holder fd is usable");
    have_channel = acq.ok;
  }

  /* (a) uid 0 has no channel holder.  It must fail closed, even if the
   * acquired channel is passed in by mistake, and it must not patch i_mode or
   * write. */
  {
    struct fake_channel f = {.value = 1};
    struct selinux_stage_io io = {&f, fake_read, fake_write};
    struct selinux_stage_request req = {
        .pid = 101,
        .caller_uid = 0,
        .channel_owner_uid = 2000,
        .has_channel = 1,
        .cve_requested = 0,
        .cve_opt_in = 0,
        .cve_target = target,
    };
    memset(&res, 0, sizeof(res));
    int rc = selinux_stage_run(&req, &io, &res);
    print_result(&res);
    ok(rc == -1, "uid 0 fails closed");
    ok(strcmp(res.reason, "no_uid0_write_channel") == 0,
       "uid 0 reason is no_uid0_write_channel");
    ok(res.i_mode_patch == 0, "uid 0 does not patch i_mode");
    ok(f.writes == 0, "uid 0 performs no write");
    ok(strstr(res.line, "i_mode_patch=0") != NULL, "uid 0 log says no i_mode");
    ok(strstr(res.line, "writes=0") != NULL, "uid 0 log says no writes");
  }

  /* (b) A direct CVE write request without the opt-in is refused.  The
   * channel is valid and owned by the uid-2000 catcher. */
  {
    struct fake_channel f = {.value = 1};
    struct selinux_stage_io io = {&f, fake_read, fake_write};
    struct selinux_stage_request req = {
        .pid = 202,
        .caller_uid = 2000,
        .channel_owner_uid = 2000,
        .has_channel = have_channel,
        .cve_requested = 1,
        .cve_opt_in = 0,
        .cve_target = target,
    };
    memset(&res, 0, sizeof(res));
    int rc = selinux_stage_run(&req, &io, &res);
    print_result(&res);
    ok(rc == -1, "direct CVE without opt-in is refused");
    ok(strcmp(res.reason, "cve_opt_in_required") == 0,
       "refusal reason is cve_opt_in_required");
    ok(f.writes == 0, "refused direct CVE performs no write");
    ok(strstr(res.line, "refused=1") != NULL, "refusal log is marked");
  }

  /* (c) The opt-in direct CVE path still executes the one-byte write. */
  {
    struct fake_channel f = {.value = 1};
    struct selinux_stage_io io = {&f, fake_read, fake_write};
    struct selinux_stage_request req = {
        .pid = 303,
        .caller_uid = 2000,
        .channel_owner_uid = 2000,
        .has_channel = have_channel,
        .cve_requested = 1,
        .cve_opt_in = 1,
        .cve_target = target,
    };
    memset(&res, 0, sizeof(res));
    int rc = selinux_stage_run(&req, &io, &res);
    print_result(&res);
    ok(rc == 0, "opt-in direct CVE succeeds");
    ok(strcmp(res.reason, "ok") == 0, "opt-in reason is ok");
    ok(f.writes == 1, "opt-in performs one write");
    ok(f.written == 0, "opt-in writes zero");
    ok(f.last_addr == target, "opt-in writes the enforcing target");
    ok(strstr(res.line, "before=1 write=1 after=0") != NULL,
       "opt-in log shows the one-byte write");
  }

  /* (d) The normal AVC path is dispatched only to the uid-2000 channel
   * holder; this policy layer performs no write itself. */
  {
    struct fake_channel f = {.value = 1};
    struct selinux_stage_io io = {&f, fake_read, fake_write};
    struct selinux_stage_request req = {
        .pid = 404,
        .caller_uid = 2000,
        .channel_owner_uid = 2000,
        .has_channel = have_channel,
        .cve_requested = 0,
        .cve_opt_in = 0,
        .cve_target = target,
    };
    memset(&res, 0, sizeof(res));
    int rc = selinux_stage_run(&req, &io, &res);
    print_result(&res);
    ok(rc == 0, "AVC request is dispatched");
    ok(strcmp(res.reason, "avc_retry") == 0, "AVC reason is avc_retry");
    ok(f.writes == 0, "AVC policy layer performs no write");
    ok(strstr(res.line, "path=avc-retry") != NULL,
       "AVC log names the relay path");
  }

  /* (e) The read-only probe reports the word it reads and cannot write, even
   * when the word is 1, i.e. the value that permits a write. */
  {
    struct fake_channel f = {.value = 1};
    struct selinux_stage_io io = {&f, fake_read, fake_write};
    struct selinux_stage_request req = {
        .pid = 505,
        .caller_uid = 2000,
        .channel_owner_uid = 2000,
        .has_channel = have_channel,
        .cve_requested = 1,
        .cve_opt_in = 0,
        .cve_read_only = 1,
        .cve_target = target,
    };
    memset(&res, 0, sizeof(res));
    int rc = selinux_stage_run(&req, &io, &res);
    print_result(&res);
    ok(rc == 0, "read-only probe succeeds");
    ok(strcmp(res.reason, "read_only") == 0, "probe reason is read_only");
    ok(f.reads == 1, "probe reads one word");
    ok(f.last_addr == target, "probe reads the enforcing target");
    ok(f.writes == 0, "probe performs no write");
    ok(strstr(res.line, "word=1") != NULL, "probe reports the value it read");
    ok(strstr(res.line, "writes=0") != NULL, "probe log says no writes");
  }

  /* (f) KDP guard: a target inside the KDP page is refused before any write,
   * even with the opt-in set, because a store there resets the phone. */
  {
    struct fake_channel f = {.value = 1};
    struct selinux_stage_io io = {&f, fake_read, fake_write};
    struct selinux_stage_request req = {
        .pid = 606,
        .caller_uid = 2000,
        .channel_owner_uid = 2000,
        .has_channel = have_channel,
        .cve_requested = 1,
        .cve_opt_in = 1,
        .cve_target = target,
        .kdp_page = target + 0x40,
    };
    memset(&res, 0, sizeof(res));
    int rc = selinux_stage_run(&req, &io, &res);
    print_result(&res);
    ok(rc == -1, "KDP page target is refused");
    ok(strcmp(res.reason, "kdp_page") == 0, "KDP refusal reason is kdp_page");
    ok(f.writes == 0, "KDP refusal performs no write");
    ok(strstr(res.line, "write=skip") != NULL, "KDP log says write=skip");
    ok(selinux_target_in_kdp_page(target, target + 0x40) == 1,
       "same KDP page is detected");
    ok(selinux_target_in_kdp_page(target, target + 0x1000) == 0,
       "next page is not the KDP page");
    ok(selinux_target_in_kdp_page(target, 0) == 0,
       "unknown KDP page leaves the guard off");
  }

  /* (g) The kdp-safe plan never asks for a store, so no KDP page is touched. */
  {
    ok(selinux_gate_plan("kdp-safe") == SELINUX_GATE_KDP_SAFE,
       "kdp-safe plan is recognised");
    ok(selinux_gate_value(SELINUX_GATE_KDP_SAFE, 1) == 1,
       "kdp-safe plan keeps the word as it is");
    ok(selinux_gate_value(SELINUX_GATE_STORE_ZERO, 1) == 0,
       "store-zero plan still names zero");
  }

  /* (h) Read-only AVC probe: hash, bucket walk and the allowed word, on fake
   * memory laid out exactly like the image (node->list at 0x28, avd at 0xc). */
  {
    static uint8_t mem[0x40000];
    const uintptr_t state = 0x1000, avc = 0x2000, n1 = 0x3000, n2 = 0x3800;
    struct mem_map mm = {mem, state, sizeof(mem)};
    uint64_t v;
    uint32_t w;
    uint16_t h16;
    memset(mem, 0, sizeof(mem));
    /* selinux_state + 0x10 = avc */
    v = avc; memcpy(mem + (state + 0x10 - state), &v, 8);
    /* node 1: ssid 7, tsid 2, tclass 1, allowed 0x40 */
    w = 7; memcpy(mem + (n1 - state) + 0x0, &w, 4);
    w = 2; memcpy(mem + (n1 - state) + 0x4, &w, 4);
    h16 = 1; memcpy(mem + (n1 - state) + 0x8, &h16, 2);
    w = 0x40; memcpy(mem + (n1 - state) + 0xc, &w, 4);
    /* node 2 chained after node 1 (other key) */
    w = 9; memcpy(mem + (n2 - state) + 0x0, &w, 4);
    w = 2; memcpy(mem + (n2 - state) + 0x4, &w, 4);
    h16 = 1; memcpy(mem + (n2 - state) + 0x8, &h16, 2);
    w = 0; memcpy(mem + (n2 - state) + 0xc, &w, 4);
    v = n2 + 0x28; memcpy(mem + (n1 - state) + 0x28, &v, 8);
    /* bucket head for ssid 7 == &n1->list */
    uint32_t slot = selinux_avc_hash(7, 2, 1);
    v = n1 + 0x28;
    memcpy(mem + (avc + 8 + slot * 8 - state), &v, 8);
    /* node 2 goes in its own bucket so the chain test stays simple */

    struct selinux_avc_io aio = {&mm, fake_mem_read};
    struct selinux_avc_probe_result pr;
    ok(selinux_avc_hash(7, 2, 1) == (uint32_t)((7 ^ (2 << 2) ^ (1 << 4)) & 0x1ff),
       "avc hash matches the image formula");
    ok(selinux_avc_probe(state, 7, 2, 1, &aio, 8, 0, &pr) == 0,
       "probe finds the node for our ssid");
    ok(pr.found == 1 && strcmp(pr.line, "") != 0, "probe reports a node");
    ok(pr.allowed == 0x40, "probe reports the allowed word");
    ok(pr.ssid == 7 && pr.tsid == 2 && pr.tclass == 1, "probe echoes the key");
    ok((pr.allowed & SELINUX_PERM_SETENFORCE) == 0,
       "setenforce bit is clear in the reported word");
    ok(strstr(pr.line, "probe=read_only") != NULL, "probe log says read_only");
    ok(pr.node == n1, "probe names the node address");

    ok(selinux_avc_probe(state, 0, 2, 1, &aio, 8, 1, &pr) == 0 && pr.ssid == 7,
       "wildcard probe finds the node without our sid");
    ok(selinux_avc_probe(state, 12345, 2, 1, &aio, 8, 0, &pr) == -1,
       "unknown ssid misses");
    ok(strstr(pr.line, "reason=miss") != NULL, "miss is reported");
    ok(selinux_avc_probe(state, 7, 2, 1, &aio, 1, 1, &pr) == 0,
       "one-node budget still finds the head node");
  }

  /* (i) Policy-load key.  The image's sel_write_load (0xffffff800851437c)
   * calls avc_has_perm with w2 = 2 (tsid), w3 = 1 (tclass) and w4 = 0x10
   * (requested), so a load and a setenforce share one node key and differ
   * only in the permission bit. */
  {
    ok(SELINUX_PERM_LOAD_POLICY == 0x10u, "load policy bit is 0x10");
    ok(SELINUX_PERM_SETENFORCE == 0x80u, "setenforce bit is 0x80");
    ok((SELINUX_PERM_LOAD_POLICY & SELINUX_PERM_SETENFORCE) == 0,
       "load and setenforce bits are distinct");
    ok(selinux_avc_hash(7, SELINUX_TSID_SELINUX, SELINUX_TCLASS_SECURITY) ==
           selinux_avc_hash(7, 2, 1),
       "load and setenforce share one bucket for the same sid");
    ok((0x09u | SELINUX_PERM_LOAD_POLICY) == 0x19u,
       "allowing the load bit keeps the denied decision intact");

    /* Dump every node of one SID: a refused open names an inode SID that the
     * policy owns, so the walk must report it rather than guess it. */
    static uint8_t dmem[0x40000];
    const uintptr_t ds = 0x1000, dcache = 0x2000;
    const uintptr_t na = 0x3000, nb = 0x3800, nc = 0x4000;
    struct mem_map dmm = {dmem, ds, sizeof(dmem)};
    struct selinux_avc_entry ents[8];
    int seen = 0;
    uint64_t dv;
    uint32_t dw;
    uint16_t dh;
    memset(dmem, 0, sizeof(dmem));
    dv = dcache;
    memcpy(dmem + 0x10, &dv, 8);
    /* Our SID 7 has two nodes: (tsid 2, class 1) and (tsid 55, class 6). */
    dw = 7; memcpy(dmem + (na - ds) + 0, &dw, 4);
    dw = 2; memcpy(dmem + (na - ds) + 4, &dw, 4);
    dh = 1; memcpy(dmem + (na - ds) + 8, &dh, 2);
    dw = 0x09; memcpy(dmem + (na - ds) + 0xc, &dw, 4);
    dw = 7; memcpy(dmem + (nb - ds) + 0, &dw, 4);
    dw = 55; memcpy(dmem + (nb - ds) + 4, &dw, 4);
    dh = 6; memcpy(dmem + (nb - ds) + 8, &dh, 2);
    dw = 0; memcpy(dmem + (nb - ds) + 0xc, &dw, 4);
    /* Another domain's node must not appear. */
    dw = 9; memcpy(dmem + (nc - ds) + 0, &dw, 4);
    dw = 2; memcpy(dmem + (nc - ds) + 4, &dw, 4);
    dh = 1; memcpy(dmem + (nc - ds) + 8, &dh, 2);
    dv = nb + 0x28; memcpy(dmem + (na - ds) + 0x28, &dv, 8);
    dv = na + 0x28;
    memcpy(dmem + (dcache + 8 + (uint64_t)selinux_avc_hash(7, 2, 1) * 8 - ds),
           &dv, 8);
    dv = nc + 0x28;
    memcpy(dmem + (dcache + 8 + (uint64_t)selinux_avc_hash(9, 2, 1) * 8 - ds),
           &dv, 8);
    struct selinux_avc_io dio = {&dmm, fake_mem_read};
    int dn = selinux_avc_dump_ssid(ds, 7, &dio, ents, 8, &seen);
    ok(dn == 2, "dump finds both nodes of our sid");
    ok(seen >= 2, "dump counts the nodes it walked");
    ok(ents[0].node == na && ents[0].tsid == 2 && ents[0].tclass == 1,
       "dump names the head node's key");
    ok(ents[0].allowed == 0x09, "dump reports the allowed word");
    ok(ents[1].node == nb && ents[1].tsid == 55 && ents[1].tclass == 6,
       "dump follows the chain and names the second key");
    ok(selinux_avc_dump_ssid(ds, 9, &dio, ents, 8, &seen) == 1 &&
           ents[0].node == nc,
       "another sid dumps only its own node");
    ok(selinux_avc_dump_ssid(ds, 12345, &dio, ents, 8, &seen) == 0,
       "unknown sid dumps nothing");
  }

  /* (j) Install liveness without the forged channel.  The old success test was
   * route bookkeeping (ok=1, count_ok=1) and never looked at the table, so a
   * dead install reported healthy; the probe then failed with EINVAL through
   * the table it was trying to verify.  This models both cases and pins the
   * negative control: a dead table must read dead, not ok. */
  {
    struct fake_install {
      int table_written; /* misc_fops points at the forged table */
      int bookkeeping_ok; /* route token + count check */
    } inst;
    /* write through the table: no .write slot => EINVAL, exactly as measured */
    #define MODEL_PROBE(i) ((i)->table_written ? 8 : -1)
    /* ASHMEM_GET_SIZE: real ashmem answers 0; no ioctl method => ENOTTY */
    #define MODEL_IOCTL(i) ((i)->table_written ? (-1) : 0)
    #define MODEL_ERRNO(i) ((i)->table_written ? ENOTTY : 0)

    /* working install */
    inst.table_written = 1;
    inst.bookkeeping_ok = 1;
    ok(MODEL_PROBE(&inst) == 8, "live table: the probe returns 8");
    ok(selinux_ashmem_live_from_ioctl(MODEL_IOCTL(&inst), MODEL_ERRNO(&inst)) ==
           1,
       "live table: the independent check says live");

    /* dead install: bookkeeping still says ok, the table is the real one */
    inst.table_written = 0;
    inst.bookkeeping_ok = 1;
    ok(MODEL_PROBE(&inst) == -1,
       "dead table: the probe cannot succeed (this is the measured EINVAL)");
    ok(selinux_ashmem_live_from_ioctl(MODEL_IOCTL(&inst), MODEL_ERRNO(&inst)) ==
           0,
       "dead table: the independent check says dead");
    ok(inst.bookkeeping_ok == 1,
       "negative control: route bookkeeping alone would still report ok");
    ok(!(selinux_ashmem_live_from_ioctl(MODEL_IOCTL(&inst),
                                        MODEL_ERRNO(&inst)) == 1),
       "negative control: the new check does not repeat the old ok");

    /* unknown error is neither live nor dead */
    ok(selinux_ashmem_live_from_ioctl(-1, EIO) == -1,
       "an unexpected errno is reported as unknown");

    /* W0 derivation: page + (W0_OFF + SKB_DATA_DELTA) == page + 0x13a0 */
    ok(PHANTOM_W0_PAGE_OFF == 0x13a0LL,
       "W0 page offset derives to 0x13a0 from the layout constants");
    ok((0x2220LL - 0xe80LL) == PHANTOM_W0_PAGE_OFF,
       "W0 derivation matches W0_OFF + SKB_DATA_DELTA");
  }

  printf("test_selinux_stage: %d checks, %d failures\n", checks, failures);
  return failures ? 1 : 0;
}

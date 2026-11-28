#include "common.h"
#include "session/runtime_config.h"
#include "session/runtime_paths.h"

using namespace ghostlock;

/* Tries before a core's refusal is reported.  core_ctl parks and wakes cores on
 * its own schedule, so one EINVAL can be a momentary park. */
static constexpr int32_t CPU_PROBE_ATTEMPTS = 8;
static constexpr useconds_t CPU_PROBE_PAUSE_US = 2000;

/* Whether this core would take a pin right now.
 *
 * The process's own affinity is not a proxy for this: the loader pins itself
 * to a single core and that mask is what sched_getaffinity() reports, so a
 * pair check built on it rejected cores that were perfectly usable and
 * silently dropped the device's pair to 0/1.  Attempt the pin instead and
 * restore the mask so the probe leaves no trace. */
static bool cpu_accepts_affinity(int32_t cpu) {
    if (cpu < 0 || cpu >= CPU_SETSIZE) return false;
    cpu_set_t saved;
    const bool have_saved = sched_getaffinity(0, sizeof(saved), &saved) == 0;
    cpu_set_t probe;
    CPU_ZERO(&probe);
    CPU_SET(cpu, &probe); // NOLINT(clang-analyzer-security.ArrayBound)
    bool accepts = false;
    for (int32_t attempt = 0; attempt < CPU_PROBE_ATTEMPTS && !accepts; attempt++) {
        if (attempt > 0) usleep(CPU_PROBE_PAUSE_US);
        accepts = sched_setaffinity(0, sizeof(probe), &probe) == 0;
    }
    if (have_saved) {
        (void) sched_setaffinity(0, sizeof(saved), &saved);
    }
    return accepts;
}

/* First two cores that take a pin, in ascending order.  Returns 0 when a
 * distinct pair was found; -1 leaves the caller's pair untouched. */
static int32_t pick_usable_pair(int32_t *main_cpu, int32_t *consumer_cpu) {
    int32_t found[2] = {-1, -1};
    int32_t count = 0;
    for (int32_t cpu = 0; cpu < CPU_SETSIZE && count < 2; cpu++) {
        if (cpu_accepts_affinity(cpu)) found[count++] = cpu;
    }
    if (count < 2) return -1;
    *main_cpu = found[0];
    *consumer_cpu = found[1];
    return 0;
}

static void runtime_config_init_cpus(config::RuntimeConfig *config) {
    config->main_cpu = 0;
    config->consumer_cpu = 1;

    if (config->main_cpu == config->consumer_cpu) {
        config->main_cpu = 0;
        config->consumer_cpu = 1;
    }

    if (!cpu_accepts_affinity(config->main_cpu) ||
        !cpu_accepts_affinity(config->consumer_cpu)) {
        pr_warning("default cores %d/%d are parked; selecting a pinned pair\n",
                   config->main_cpu, config->consumer_cpu);
        if (pick_usable_pair(&config->main_cpu, &config->consumer_cpu) != 0) {
            pr_warning("fewer than two pinnable cores; keeping 0/1\n");
            config->main_cpu = 0;
            config->consumer_cpu = 1;
        }
    }
}

static int32_t runtime_config_validate_cpus(config::RuntimeConfig *config) {
    if (config->main_cpu == config->consumer_cpu) {
        pr_warning("main and consumer cores are the same (%d)\n", config->main_cpu);
        return -1;
    }
    if (config->main_cpu < 0 || config->main_cpu >= CPU_SETSIZE ||
        config->consumer_cpu < 0 || config->consumer_cpu >= CPU_SETSIZE) {
        pr_warning("profile cores %d/%d are outside the supported CPU range\n",
                   config->main_cpu, config->consumer_cpu);
        return -1;
    }
    /* A parked core refuses the pin but comes back on its own; note it and keep
     * the profile's pair rather than trading the device's routing pair for a
     * fallback that outlives the park. */
    if (!cpu_accepts_affinity(config->main_cpu)) {
        pr_info("core %d is parked at probe time; keeping the profile pair\n",
                config->main_cpu);
    }
    if (!cpu_accepts_affinity(config->consumer_cpu)) {
        pr_info("core %d is parked at probe time; keeping the profile pair\n",
                config->consumer_cpu);
    }
    return 0;
}

/* Apply profile CPU recommendations only where Kotlin/environment did not
 * make an explicit selection. Existing explicit choices remain authoritative. */
int32_t ghostlock::config::RuntimeConfig::apply_profile(const profile::TargetProfile *profile) {
    const profile::execution_settings *e = profile->execution();
    if (!e) return -1;
    int32_t old_main = main_cpu;
    int32_t old_consumer = consumer_cpu;
    main_cpu = static_cast<int32_t>(profile->recommended_main_cpu());
    consumer_cpu = static_cast<int32_t>(profile->recommended_consumer_cpu());
    if (runtime_config_validate_cpus(this) != 0) {
        main_cpu = old_main;
        consumer_cpu = old_consumer;
    }
    return 0;
}

static void runtime_config_init_paths(config::RuntimeConfig *config) {
    const char *home = getenv("GHOSTLOCK_HOME");
    if (!home || !home[0]) home = getenv("TMPDIR");
    if (!home || !home[0]) home = "/data/local/tmp";
    config->home_dir = ghostlock::config::normalize_home_dir(home);
    config->root_script_path = ghostlock::config::root_script_file(config->home_dir);

    const char *ksu_log = getenv("GHOSTLOCK_KSU_LOG");
    config->ksu_log_path = (ksu_log && ksu_log[0])
                               ? std::string(ksu_log)
                               : config->home_dir + "/.ghostlock_ksu.log";

    /* The value is embedded in shell single quotes by write_root_script;
     * escape ' so a quote in the path cannot break the script. */
    const char *ksud = getenv("GHOSTLOCK_KSUD");
    if (ksud && ksud[0]) {
        std::string escaped;
        for (const char *p = ksud; *p; p++) {
            if (*p == '\'') escaped += "'\''";
            else escaped += *p;
        }
        config->ksud_path = std::move(escaped);
    }
}

/* Capture all process environment and CPU/path choices exactly once. Input:
 * writable config; output: 0/-1 with the validated CPU pair. */
int32_t ghostlock::config::RuntimeConfig::init() {
    main_cpu = 0;
    consumer_cpu = 1;
    home_dir.clear();
    root_script_path.clear();
    ksu_log_path.clear();
    ksud_path.clear();
    debug_dir.clear();

    runtime_config_init_cpus(this);
    runtime_config_init_paths(this);

    return 0;
}

/* Log the immutable runtime snapshot. Input: initialized config; output: logs. */
void ghostlock::config::RuntimeConfig::log() const {
    pr_info("cpu pair: main=%d consumer=%d\n", main_cpu, consumer_cpu);
    pr_info("runtime home=%s script=%s\n", home_dir.c_str(),
            root_script_path.c_str());
}

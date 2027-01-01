# SRM — Samsung Root Manager (userspace backend)
# Builds with the host toolchain and with the Android NDK.
#
#   make            build srmd + srm (host)
#   make test       unit tests + daemon/client integration test + manager unit tests
#   make NDK_ROOT=… android   build for arm64 Android (device install)
#
# Host policy tests need libsepol-dev (sepol headers and -lsepol). The Android
# libjailbreak.so links a static libsepol 3.5 archive built by
# tools/build_libsepol_android.sh (cached under out/third_party). The bundled
# dynamic BusyBox 1.36.1 is built by tools/build_busybox_android.sh from the
# pinned tarball, tools/busybox_android.config and tools/busybox_android.patch.

CC      ?= cc
CFLAGS  ?= -O2 -std=c11 -Wall -Wextra -Wno-unused-parameter
CFLAGS  += -D_GNU_SOURCE -pthread
LDFLAGS ?= -pthread

LIB_SRC = src/policy.c src/module.c src/proto.c src/peer.c src/zygisk.c src/soft_reboot.c src/profile.c
POLICY_SRC = src/jailbreak_policy.c
POLICY_HDR = src/jailbreak_policy.h
# Module sepolicy.rule merging uses libsepol internals (avtab, policydb index,
# hashtab) that the shared library hides. Prefer the static archive, which
# exports them, for the host policy test.
LIBSEPOL_HOST_A := $(shell pkg-config --variable=libdir libsepol 2>/dev/null)/libsepol.a
ifneq ($(wildcard $(LIBSEPOL_HOST_A)),)
LIBSEPOL_HOST_LIBS := $(LIBSEPOL_HOST_A)
else
LIBSEPOL_HOST_LIBS := -lsepol
endif
BINS    = srmd srm ksud su bpf_diag
TESTBIN = test_srm
test_ksud = test_ksud
test_selinux_stage = test_selinux_stage
test_jailbreak_policy = test_jailbreak_policy
test_bpf_diag = test_bpf_diag
test_zygisk = test_zygisk
test_soft_reboot = test_soft_reboot
test_risk = test_risk
STAGE_HDR = tests/support/selinux_stage.h

all: $(BINS)

srmd: src/srmd.c $(LIB_SRC) src/srm.h src/soft_reboot.h src/risk.c src/risk.h
	$(CC) $(CFLAGS) -o $@ src/srmd.c $(LIB_SRC) src/risk.c $(LDFLAGS) -lz

srm: src/srm.c $(LIB_SRC) src/srm.h
	$(CC) $(CFLAGS) -o $@ src/srm.c $(LIB_SRC) $(LDFLAGS)

# KernelSU-compatible command surface: translates ksud verbs into srm calls.
ksud: src/ksud.c src/ksud.h src/risk.c src/risk.h
	$(CC) $(CFLAGS) -o $@ src/ksud.c src/risk.c $(LDFLAGS) -lz

# App-facing su client installed into the zygote overlay as /system/bin/su.
su: src/su.c src/proto.c src/profile.c src/peer.c src/srm.h
	$(CC) $(CFLAGS) -o $@ src/su.c src/proto.c src/profile.c src/peer.c $(LDFLAGS)

bpf_diag: src/bpf_diag.c src/bpf_diag.h
	$(CC) $(CFLAGS) -o $@ src/bpf_diag.c $(LDFLAGS)

$(TESTBIN): tests/test_srm.c $(LIB_SRC) src/srm.h
	$(CC) $(CFLAGS) -Isrc -o $@ tests/test_srm.c $(LIB_SRC) $(LDFLAGS)

$(test_ksud): tests/test_ksud.c src/ksud.c src/ksud.h src/risk.c src/risk.h
	$(CC) $(CFLAGS) -DKSUD_NO_MAIN -Isrc -o $@ tests/test_ksud.c src/ksud.c src/risk.c $(LDFLAGS) -lz

$(test_risk): tests/test_risk.c src/risk.c src/risk.h
	$(CC) $(CFLAGS) -Isrc -o $@ tests/test_risk.c src/risk.c $(LDFLAGS) -lz

$(test_selinux_stage): tests/test_selinux_stage.c $(STAGE_HDR)
	$(CC) $(CFLAGS) -Itests/support -o $@ tests/test_selinux_stage.c tests/support/kdp_target.c

$(test_jailbreak_policy): tests/test_jailbreak_policy.c $(POLICY_SRC) $(POLICY_HDR)
	$(CC) $(CFLAGS) -Isrc -o $@ tests/test_jailbreak_policy.c $(POLICY_SRC) $(LDFLAGS) -lz $(LIBSEPOL_HOST_LIBS)

$(test_bpf_diag): tests/test_bpf_diag.c src/bpf_diag.c src/bpf_diag.h
	$(CC) $(CFLAGS) -DBPF_DIAG_NO_MAIN -Isrc -o $@ tests/test_bpf_diag.c src/bpf_diag.c $(LDFLAGS)

$(test_zygisk): tests/test_zygisk.c $(LIB_SRC) src/zygisk.h src/srm.h
	$(CC) $(CFLAGS) -Isrc -o $@ tests/test_zygisk.c $(LIB_SRC) $(LDFLAGS)

$(test_soft_reboot): tests/test_soft_reboot.c src/soft_reboot.c src/soft_reboot.h $(LIB_SRC) src/srm.h
	$(CC) $(CFLAGS) -Isrc -o $@ tests/test_soft_reboot.c $(LIB_SRC) $(LDFLAGS)

# Host tests for the manager app's pure Kotlin layer (parsers, service state,
# settings persistence). Needs a JDK and an Android SDK; it does not touch a
# device. The SDK comes from ANDROID_HOME / ANDROID_SDK_ROOT, manager/
# local.properties (untracked), or the usual install locations, so a fresh
# checkout runs without a machine-specific file.
ANDROID_HOME ?= $(ANDROID_SDK_ROOT)
ifeq ($(strip $(ANDROID_HOME)),)
ANDROID_HOME := $(patsubst %/platforms,%,$(firstword $(wildcard \
  $(HOME)/Android/Sdk/platforms /usr/lib/android-sdk/platforms \
  $(LOCALAPPDATA)/Android/Sdk/platforms)))
endif

manager-test:
	@test -n "$(ANDROID_HOME)" || { \
	  echo "manager-test needs the Android SDK: set ANDROID_HOME or put" >&2; \
	  echo "sdk.dir=/path/to/Android/Sdk in manager/local.properties" >&2; \
	  exit 2; }
	cd manager && ANDROID_HOME=$(ANDROID_HOME) $(SHELL) ./gradlew --console=plain :app:testDebugUnitTest

test: $(TESTBIN) $(test_jailbreak_policy) $(test_ksud) $(test_risk) $(test_selinux_stage) $(test_bpf_diag) $(test_zygisk) $(test_soft_reboot) $(BINS)
	./$(TESTBIN)
	./$(test_jailbreak_policy)
	./$(test_ksud)
	./$(test_risk)
	./$(test_selinux_stage)
	./$(test_bpf_diag)
	./$(test_zygisk)
	./$(test_soft_reboot)
	bash tests/module_install_test.sh
	bash tests/integration.sh ./srmd ./srm
	bash tests/session_lifetime_output_test.sh ./srmd ./srm
	$(MAKE) manager-test

# C-only subset: no Android SDK needed.
test-c: $(TESTBIN) $(test_jailbreak_policy) $(test_ksud) $(test_risk) $(test_selinux_stage) $(test_bpf_diag) $(test_zygisk) $(test_soft_reboot) $(BINS)
	./$(TESTBIN)
	./$(test_jailbreak_policy)
	./$(test_ksud)
	./$(test_risk)
	./$(test_selinux_stage)
	./$(test_bpf_diag)
	./$(test_zygisk)
	./$(test_soft_reboot)
	bash tests/module_install_test.sh
	bash tests/integration.sh ./srmd ./srm
	bash tests/session_lifetime_output_test.sh ./srmd ./srm

# Cross-compile for the device; needs NDK_ROOT pointing at an NDK install.
NDK_ROOT ?=
TOOLCHAIN := $(NDK_ROOT)/toolchains/llvm/prebuilt/linux-x86_64/bin
CC_ANDROID = $(TOOLCHAIN)/aarch64-linux-android29-clang
CC_ANDROID32 = $(TOOLCHAIN)/armv7a-linux-androideabi29-clang

ANDROID_OUT = out/android
LIBSEPOL_ANDROID = $(ANDROID_OUT)/libsepol.a
LIBSEPOL_ANDROID_INC = out/third_party/libsepol-3.5/libsepol/include

android:
	@test -n "$(NDK_ROOT)" || { echo "set NDK_ROOT to an NDK install"; exit 1; }
	mkdir -p $(ANDROID_OUT)
	NDK_ROOT="$(NDK_ROOT)" bash tools/build_libsepol_android.sh
	NDK_ROOT="$(NDK_ROOT)" bash tools/build_busybox_android.sh
	$(CC_ANDROID) $(CFLAGS) -static-libgcc -o $(ANDROID_OUT)/srmd src/srmd.c $(LIB_SRC) src/risk.c -lz
	$(CC_ANDROID) $(CFLAGS) -static-libgcc -o $(ANDROID_OUT)/srm src/srm.c $(LIB_SRC)
	$(CC_ANDROID) $(CFLAGS) -static-libgcc -o $(ANDROID_OUT)/ksud src/ksud.c src/risk.c -lz
	$(CC_ANDROID) $(CFLAGS) -static-libgcc -o $(ANDROID_OUT)/su src/su.c src/proto.c src/profile.c src/peer.c
	$(CC_ANDROID) $(CFLAGS) -static-libgcc -o $(ANDROID_OUT)/bpf_diag src/bpf_diag.c
	$(CC_ANDROID) -O2 -std=gnu11 -Wall -Wextra -fPIC -D_GNU_SOURCE -I$(LIBSEPOL_ANDROID_INC) -ffunction-sections -fdata-sections -shared -Wl,--gc-sections -o $(ANDROID_OUT)/libjailbreak.so src/jailbreak_helper.c $(POLICY_SRC) $(LIBSEPOL_ANDROID)
	$(CC_ANDROID) -O2 -std=gnu11 -Wall -Wextra -fPIC -D_GNU_SOURCE -shared -o $(ANDROID_OUT)/libexecshim.so src/exec_shim.c -ldl
	$(CC_ANDROID32) -O2 -std=gnu11 -Wall -Wextra -fomit-frame-pointer -fPIC -D_GNU_SOURCE -shared -o $(ANDROID_OUT)/libexecshim32.so src/exec_shim.c -ldl
	@echo "built $(ANDROID_OUT)/srmd $(ANDROID_OUT)/srm $(ANDROID_OUT)/su $(ANDROID_OUT)/bpf_diag $(ANDROID_OUT)/libjailbreak.so $(ANDROID_OUT)/libexecshim.so $(ANDROID_OUT)/libexecshim32.so $(ANDROID_OUT)/busybox"; file $(ANDROID_OUT)/srmd | cut -c1-100

clean:
	rm -f $(BINS) $(TESTBIN) $(test_ksud) $(test_risk) $(test_selinux_stage) $(test_jailbreak_policy) $(test_bpf_diag) $(test_zygisk) $(test_soft_reboot)

.PHONY: all test test-c android manager-test clean

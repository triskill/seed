# Makefile — Seed v0.1 dev workflow (Linux).
#
# Quick start for a new dev:
#   make install    # one-time: install Android SDK, emulator, AVD
#   make build      # build the debug APK
#   make run        # start the local x86_64 emulator, install APK, launch app
#   make backend    # start dev backend in the background
#   make stop       # stop the emulator and the backend
#   make test       # run backend tests
#   make verify     # Python tests/static checks + Android JVM tests/lint
#   make clean      # clean android build outputs and python caches
#
# Override the SDK location with ANDROID_HOME=/path/to/sdk on the
# command line or in your environment. Default: $$HOME/android-sdk.
#
# This Makefile is intentionally simple — every target is a short
# sequence of shell commands with a clear status message. No clever
# abstractions, no auto-generated wrappers.

# ---- Configuration ---------------------------------------------------------

# Respect ANDROID_HOME if set (env or command-line `make ANDROID_HOME=...`),
# otherwise default to ~/android-sdk. The `?=` operator is what makes
# this work without warnings: it sets the variable only when unset.
ANDROID_HOME ?= $(HOME)/android-sdk
export ANDROID_HOME

# Versions pinned to match the app's build.gradle.kts.
ANDROID_PLATFORM    := android-36
ANDROID_BUILD_TOOLS := 35.0.0
# Local development uses the accelerated native x86_64 Android image. ARM64
# remains available through `make run-phone-test` for physical-device testing.
# Keep API 34 deliberately for older-device compatibility testing.
SYSTEM_IMAGE       := system-images;android-34;default;x86_64
SYSTEM_IMAGE_ABI   := $(word 4,$(subst ;, ,$(SYSTEM_IMAGE)))
SYSTEM_IMAGE_SYS_DIR := $(subst ;,/,$(SYSTEM_IMAGE))/
AVD_NAME           := seed_dev

# Runtime generation is always explicit because it builds a large asset.
# Default to the local x86_64 AVD; use RUNTIME_ARCH=arm64 for a phone.
RUNTIME_ARCH ?= x86_64

# Pin this Makefile's emulator to a known serial so its adb commands remain
# unambiguous when another AVD or a physical device is connected.
# Android uses the even console port as the serial and the following port for adb.
EMULATOR_PORT ?= 5556
EMULATOR_SERIAL := emulator-$(EMULATOR_PORT)
ADB_EMULATOR = $(ADB) -s $(EMULATOR_SERIAL)

# GPU mode for the emulator. The default `auto` resolves to
# `host` (Vulkan passthrough) on systems with a discrete GPU,
# which crashes silently on some dual-GPU setups (Intel +
# NVIDIA, AMD + NVIDIA, etc.) — the emulator process dies a
# few seconds after `Boot completed`, before adb ever
# registers the device. `swiftshader` is pure software
# rendering: slower, but stable across all GPU configs.
# Note: `swiftshader_indirect` still uses the host GPU and
# inherits the crash. Override on the command line with
# `make run EMULATOR_GPU=host` if you have working drivers.
EMULATOR_GPU ?= swiftshader

# Pin AVD location inside ANDROID_HOME so it's deterministic across
# machines (newer cmdline-tools default to $XDG_CONFIG_HOME/.android/avd,
# which is harder to reference from a Makefile).
ANDROID_AVD_HOME   := $(ANDROID_HOME)/avd
export ANDROID_AVD_HOME

# Tool locations inside the SDK.
SDKMANAGER := $(ANDROID_HOME)/cmdline-tools/latest/bin/sdkmanager
AVDMANAGER := $(ANDROID_HOME)/cmdline-tools/latest/bin/avdmanager
EMULATOR   := $(ANDROID_HOME)/emulator/emulator
ADB        := $(ANDROID_HOME)/platform-tools/adb

# App identity (mirrors build.gradle.kts).
APK          := android/app/build/outputs/apk/debug/app-debug.apk
# Unsigned release output: signing configuration and private keys are not set here.
# Gradle writes this fixed path; the fresh-build gate rejects custom PLAY_BUNDLE.
override RELEASE_BUNDLE_OUTPUT := android/app/build/outputs/bundle/release/app-release.aab
PLAY_BUNDLE ?= $(RELEASE_BUNDLE_OUTPUT)
PLAY_ARTIFACT ?= $(PLAY_BUNDLE)
# Play beta ABI is independent of the local AVD/runtime generation defaults.
PLAY_ABI ?= arm64-v8a
APP_ID       := cz.trety.seed
APP_ACTIVITY := cz.trety.seed.MainActivity

# Process bookkeeping.
BACKEND_LOG  := backend.log
BACKEND_PID  := backend.pid
EMULATOR_LOG := emulator.log
EMULATOR_PID := emulator.pid

# Boot wait timeout (first boot can take 60-120s).
BOOT_TIMEOUT := 180

# cmdline-tools (Linux). Bump via this single URL when a new
# stable is needed.
CMDLINE_TOOLS_URL := https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip

# ---- Phony entry points ----------------------------------------------------

.PHONY: help
help:  ## show this help (auto-generated)
	@awk 'BEGIN {printf "Seed v0.1 dev Makefile\n\nUsage: make <target>\n\nTargets:\n"} \
		/^[a-zA-Z0-9_-]+:.*##/ { \
			target = $$1; sub(/:$$/, "", target); \
			desc = $$0; sub(/^[^#]*##[ \t]*/, "", desc); \
			printf "  \033[36m%-12s\033[0m %s\n", target, desc; \
		}' $(MAKEFILE_LIST)

.PHONY: install
install: check-deps cmdline-tools licenses sdk-packages avd  ## one-time: install Android SDK, emulator, AVD
	@echo ""
	@echo "Install complete. ANDROID_HOME=$(ANDROID_HOME)"
	@echo "AVD '$(AVD_NAME)' is ready."
	@echo "Next: \`make build\` then \`make run\`."

.PHONY: build
build:  ## build the debug APK
	@echo ">> Building debug APK..."
	@cd android && ./gradlew :app:assembleDebug
	@echo ">> APK ready: $(APK)"

.PHONY: bundle-release release-check check-play-artifact verify-play-tools
bundle-release:  ## build unsigned release AAB without generating runtime assets
	@cd android && ./gradlew :app:bundleRelease
	@echo ">> Unsigned bundle ready: $(RELEASE_BUNDLE_OUTPUT)"

release-check:  ## build then inspect the freshly built unsigned release AAB
	@if [ "$(PLAY_BUNDLE)" != "$(RELEASE_BUNDLE_OUTPUT)" ]; then \
		echo "!! release-check requires PLAY_BUNDLE=$(RELEASE_BUNDLE_OUTPUT); use PLAY_ARTIFACT for manual audits" >&2; exit 2; \
	fi
	@$(MAKE) --no-print-directory bundle-release
	@python3 scripts/check-play-artifact.py "$(PLAY_BUNDLE)" --expected-abi "$(PLAY_ABI)" --verify-payload

check-play-artifact:  ## inspect Play APK/AAB for the beta ABI and release contract
	@python3 scripts/check-play-artifact.py "$(PLAY_ARTIFACT)" --expected-abi "$(PLAY_ABI)" --verify-payload

.PHONY: verify-pi-broker
verify-pi-broker:  ## offline provider + Kotlin exchange; SEED_PI_PACKAGE must be an absolute trusted Pi extraction
	@node --test runtime/provider-broker/test/*.test.mjs
	@PYTHONPATH="$(CURDIR)/backend" .venv/bin/python runtime/provider-broker/test/roles.py
	@.venv/bin/python runtime/provider-broker/test/mapping.py
	@cd android && SEED_TEST_NODE="$$(command -v node)" ./gradlew -PpinnedBrokerExchange=true \
		:broker-fixture-server:testDebugUnitTest --tests '*PinnedExchangeTest'

verify-play-tools:  ## run all Play release tool fixture tests (no device)
	@node --test scripts/tests/pi-tools-manager.test.mjs scripts/tests/patch-pi-rpc.test.mjs
	@python3 -m unittest discover -s scripts/tests -p 'test_play_*.py'
	@python3 -m unittest discover -s scripts/tests -p 'test_runtime_inventory.py'
	@python3 -m unittest discover -s scripts/tests -p 'test_release_check.py'
	@python3 -m unittest discover -s scripts/tests -p 'test_termux_rebuild.py'

.PHONY: runtime
runtime: override export RUNTIME_ARCH := $(value RUNTIME_ARCH)
runtime:  ## explicitly build direct-native arm64 or x86_64 runtime assets
	@case "$$RUNTIME_ARCH" in \
		arm64|x86_64) ;; \
		*) echo "!! unsupported runtime architecture: $$RUNTIME_ARCH (expected arm64 or x86_64)" >&2; exit 2 ;; \
	esac
	@./scripts/build-runtime.sh

.PHONY: check-runtime-arch
check-runtime-arch:
	@emulator_abi="$(SYSTEM_IMAGE_ABI)"; \
	case "$$emulator_abi" in \
		x86_64|arm64-v8a) ;; \
		*) echo "!! unsupported emulator ABI: $$emulator_abi (expected x86_64 or arm64-v8a)" >&2; exit 2 ;; \
	esac; \
	for lib in libproot.so libproot-loader.so libtalloc.so libandroid-shmem.so; do \
		./scripts/check-runtime-arch.sh "$$emulator_abi" "android/app/src/main/jniLibs/$$emulator_abi/$$lib" || exit 1; \
	done

# `make run` performs lightweight preflights before recursively
# invoking `make build`, so even parallel make cannot start Gradle for
# runtime assets that do not match the configured emulator.
#
# Backgrounding note: we use `setsid nohup ... < /dev/null &` to
# fully detach the emulator from make's controlling terminal
# (nohup alone ignores SIGHUP, setsid puts it in a new session
# so SIGINT doesn't reach it either). The `2>/dev/null` redirect
# on the start-server call suppresses the "daemon not running"
# / "daemon started successfully" output that adb prints to
# stderr. The `timeout 30` cap on `wait-for-device` keeps a
# crashed emulator from hanging the Makefile indefinitely.
.PHONY: run
run: check-deps check-runtime-arch  ## start emulator, install APK, launch app
	@$(MAKE) --no-print-directory build
	@AVD_CFG="$(ANDROID_AVD_HOME)/$(AVD_NAME).avd/config.ini"; \
	expected_sysdir="$(SYSTEM_IMAGE_SYS_DIR)"; \
	if [ ! -f "$$AVD_CFG" ]; then \
		echo "!! AVD '$(AVD_NAME)' not found. Run \`make install\` first."; \
		exit 1; \
	fi; \
	actual_sysdir=$$(awk -F= '$$1 ~ /^[[:space:]]*image\.sysdir\.1[[:space:]]*$$/ { gsub(/^[[:space:]]+|[[:space:]]+$$/, "", $$2); sub(/^\/+/, "", $$2); print $$2; exit }' "$$AVD_CFG"); \
	normalized_expected_sysdir=$$(printf '%s' "$$expected_sysdir" | sed 's#^/##'); \
	if [ "$$actual_sysdir" != "$$normalized_expected_sysdir" ]; then \
		echo "!! AVD '$(AVD_NAME)' does not use $(SYSTEM_IMAGE). Run \`make avd\` to recreate it."; \
		exit 1; \
	fi
	@# The PID is Make-owned, but older runs had no fixed serial. Do not issue
	@# bare adb commands to some other attached device in that case.
	@if [ -f $(EMULATOR_PID) ]; then \
		if kill -0 $$(cat $(EMULATOR_PID)) 2>/dev/null; then \
			if $(ADB_EMULATOR) get-state 2>/dev/null | grep -qx device; then \
				echo ">> Emulator already running as $(EMULATOR_SERIAL) (pid $$(cat $(EMULATOR_PID)))."; \
			else \
				echo ">> Replacing Make-owned emulator that is not $(EMULATOR_SERIAL)."; \
				kill $$(cat $(EMULATOR_PID)) 2>/dev/null || true; \
				rm -f $(EMULATOR_PID); \
			fi; \
		else \
			rm -f $(EMULATOR_PID); \
		fi; \
	fi
	@if [ ! -f $(EMULATOR_PID) ] || ! kill -0 $$(cat $(EMULATOR_PID)) 2>/dev/null; then \
		echo ">> Starting emulator '$(AVD_NAME)' as $(EMULATOR_SERIAL) (log: $(EMULATOR_LOG))..."; \
		rm -f $(EMULATOR_PID); \
		setsid nohup $(EMULATOR) -avd $(AVD_NAME) -port $(EMULATOR_PORT) \
			-no-snapshot-load -no-audio -gpu $(EMULATOR_GPU) \
			> $(EMULATOR_LOG) 2>&1 < /dev/null & \
		echo $$! > $(EMULATOR_PID); \
		sleep 2; \
		if ! kill -0 $$(cat $(EMULATOR_PID)) 2>/dev/null; then \
			echo "!! Emulator failed to start. Check $(EMULATOR_LOG)."; \
			rm -f $(EMULATOR_PID); \
			exit 1; \
		fi; \
	fi
	@echo ">> Waiting for adb to see the device..."
	@$(ADB) start-server >/dev/null 2>&1
	@if ! timeout 30 $(ADB_EMULATOR) wait-for-device; then \
		echo "!! adb never saw the emulator after 30s. Tail of $(EMULATOR_LOG):"; \
		tail -20 $(EMULATOR_LOG) | sed 's/^/    /'; \
		exit 1; \
	fi
	@echo ">> Waiting for boot to complete (up to $(BOOT_TIMEOUT)s)..."
	@i=0; while [ "$$($(ADB_EMULATOR) shell getprop sys.boot_completed | tr -d '\r')" != "1" ]; do \
		i=$$((i+1)); \
		if [ $$i -ge $(BOOT_TIMEOUT) ]; then \
			echo "!! Boot timeout after $(BOOT_TIMEOUT)s. Check $(EMULATOR_LOG)."; \
			exit 1; \
		fi; \
		sleep 1; \
	done
	@echo ">> Installing APK..."
	@$(ADB_EMULATOR) install -r $(APK)
	@echo ">> Launching $(APP_ID)/$(APP_ACTIVITY)..."
	@$(ADB_EMULATOR) shell am start -n $(APP_ID)/$(APP_ACTIVITY)
	@echo ">> App launched. Attach: \`adb -s $(EMULATOR_SERIAL) shell\` or \`adb -s $(EMULATOR_SERIAL) logcat\`."

# `run-phone-test` targets a real arm64 phone connected via USB.  Its
# runtime preflight deliberately differs from `make run`: a phone does not
# need KVM, but it must have an ARM64 PRoot *and* an ARM64 guest rootfs.
# Requires USB debugging to be enabled and the computer's adb RSA key approved.
# To select one of several authorized phones: make run-phone-test DEVICE_ID=<serial>
.PHONY: check-phone-deps
check-phone-deps:
	@command -v java >/dev/null || { \
		echo "!! java not found. Install: sudo apt install openjdk-17-jdk"; exit 1; }
	@command -v file >/dev/null || { \
		echo "!! file not found. Install: sudo apt install file"; exit 1; }
	@command -v tar >/dev/null || { \
		echo "!! tar not found. Install: sudo apt install tar"; exit 1; }
	@[ -x "$(ADB)" ] || { \
		echo "!! adb not found at $(ADB). Run `make install` or set ANDROID_HOME."; exit 1; }

# Rebuild only when the published bundle is missing or not arm64.  Checking
# busybox inside the compressed rootfs catches a stale or wrong-architecture
# rootfs paired with otherwise-valid ARM64 native libraries.
.PHONY: ensure-phone-runtime
ensure-phone-runtime:
	@set -e; \
	runtime_ok=1; \
	for lib in libproot.so libproot-loader.so libtalloc.so libandroid-shmem.so; do \
		./scripts/check-runtime-arch.sh arm64-v8a "android/app/src/main/jniLibs/arm64-v8a/$$lib" >/dev/null 2>&1 || runtime_ok=0; \
	done; \
	if [ ! -f android/app/src/main/assets/linux/rootfs.tar.gz ] || \
		! tar -xOzf android/app/src/main/assets/linux/rootfs.tar.gz bin/busybox 2>/dev/null | \
			file - | grep -q 'ARM aarch64'; then \
		runtime_ok=0; \
	fi; \
	if [ "$$runtime_ok" -eq 1 ]; then \
		echo ">> Verified existing arm64 PRoot + Alpine runtime."; \
	else \
		echo ">> Building arm64 PRoot + Alpine runtime (first run takes a few minutes)..."; \
		$(MAKE) --no-print-directory RUNTIME_ARCH=arm64 runtime; \
	fi
	@for lib in libproot.so libproot-loader.so libtalloc.so libandroid-shmem.so; do \
		./scripts/check-runtime-arch.sh arm64-v8a "android/app/src/main/jniLibs/arm64-v8a/$$lib" || exit 1; \
	done
	@tar -xOzf android/app/src/main/assets/linux/rootfs.tar.gz bin/busybox 2>/dev/null | \
		file - | grep -q 'ARM aarch64' || { \
		echo "!! rootfs is not an ARM64 Alpine runtime; rebuild with RUNTIME_ARCH=arm64." >&2; exit 1; \
	}

.PHONY: phone-install
phone-install:
	@set -eu; \
	adb="$(ADB)"; requested="$(DEVICE_ID)"; \
	if [ -n "$$requested" ]; then \
		state=$$($$adb -s "$$requested" get-state 2>/dev/null || true); \
		if [ "$$state" != "device" ]; then \
			echo "!! DEVICE_ID=$$requested is not an authorized adb device (state: $${state:-missing})." >&2; \
			$$adb devices -l >&2; exit 1; \
		fi; \
		serial="$$requested"; \
	else \
		serials=$$($$adb devices | awk 'NR > 1 && $$2 == "device" { print $$1 }'); \
		count=$$(printf '%s\n' "$$serials" | sed '/^$$/d' | wc -l | tr -d ' '); \
		if [ "$$count" -eq 0 ]; then \
			echo "!! No authorized USB device. Enable USB debugging, accept the RSA prompt, then retry." >&2; \
			$$adb devices -l >&2; exit 1; \
		fi; \
		if [ "$$count" -gt 1 ]; then \
			echo "!! More than one authorized device is connected; choose one:" >&2; \
			printf '%s\n' "$$serials" >&2; \
			echo "   make run-phone-test DEVICE_ID=<serial>" >&2; exit 1; \
		fi; \
		serial="$$serials"; \
	fi; \
	abi=$$($$adb -s "$$serial" shell getprop ro.product.cpu.abi | tr -d '\r'); \
	if [ "$$abi" != "arm64-v8a" ]; then \
		echo "!! $$serial reports ABI '$$abi'; this APK embeds only arm64-v8a host executables." >&2; exit 1; \
	fi; \
	echo ">> Installing APK on $$serial (ABI $$abi)..."; \
	$$adb -s "$$serial" install -r "$(APK)"; \
	echo ">> Launching $(APP_ID)/$(APP_ACTIVITY)..."; \
	$$adb -s "$$serial" shell am start -W -n "$(APP_ID)/$(APP_ACTIVITY)"; \
	echo ">> App launched. Runtime extraction and PRoot backend startup continue in-app."

.PHONY: run-phone-test
run-phone-test: check-phone-deps ensure-phone-runtime  ## build native ARM64 APK, install + launch on USB phone
	@$(MAKE) --no-print-directory build
	@$(MAKE) --no-print-directory phone-install

.PHONY: check-apk-runtime
check-apk-runtime:  ## verify APK contains the runtime matching SYSTEM_IMAGE
	@./scripts/check-apk-runtime.sh "$(APK)" "$(SYSTEM_IMAGE_ABI)"

.PHONY: backend
backend:  ## start dev backend in background (logs: backend.log, pid: backend.pid)
	@if [ -f $(BACKEND_PID) ] && kill -0 $$(cat $(BACKEND_PID)) 2>/dev/null; then \
		echo ">> Backend already running (pid $$(cat $(BACKEND_PID)))."; \
		exit 0; \
	fi
	@echo ">> Starting backend (uvicorn :7777)..."
	@rm -f $(BACKEND_PID)
	@nohup ./backend/scripts/dev.sh > $(BACKEND_LOG) 2>&1 & \
	echo $$! > $(BACKEND_PID)
	@sleep 1
	@if kill -0 $$(cat $(BACKEND_PID)) 2>/dev/null; then \
		echo ">> Backend running (pid $$(cat $(BACKEND_PID))), log: $(BACKEND_LOG)"; \
	else \
		echo "!! Backend failed to start. See $(BACKEND_LOG)."; \
		rm -f $(BACKEND_PID); \
		exit 1; \
	fi

.PHONY: stop
stop:  ## stop the emulator and the backend
	@echo ">> Stopping backend..."
	@if [ -f $(BACKEND_PID) ]; then \
		kill $$(cat $(BACKEND_PID)) 2>/dev/null || true; \
		rm -f $(BACKEND_PID); \
	else \
		ps -ef | grep '[s]eed_backend.service:app' | awk '{print $$2}' | xargs -r kill 2>/dev/null || true; \
	fi
	@echo ">> Stopping emulator..."
	@if [ -f $(EMULATOR_PID) ] && kill -0 $$(cat $(EMULATOR_PID)) 2>/dev/null; then \
		kill $$(cat $(EMULATOR_PID)) 2>/dev/null || true; \
		rm -f $(EMULATOR_PID); \
	else \
		$(ADB_EMULATOR) emu kill 2>/dev/null || true; \
	fi
	@echo ">> Stopped."

.PHONY: test
test:  ## run backend + webapp tests (from repo root so both suites are picked up)
	@.venv/bin/python -m pytest backend/ webapp/

# Verification uses the editable dev installs in .venv. No emulator, device,
# runtime assets, or generated rootfs are needed for these checks.
.PHONY: verify verify-python verify-python-static verify-android
verify: verify-python verify-python-static verify-android  ## run Python and Android CI checks locally

verify-python:  ## run both Python suites
	@.venv/bin/python -m pytest backend/ webapp/

# Deliberately scoped to baseline-clean rules/modules. Expand only after fixing
# existing diagnostics; do not suppress failures or claim full-project coverage.
verify-python-static:  ## run incremental Python lint and type checks
	@.venv/bin/ruff check --target-version py311 --select E4,E7,E9,F821,F823 backend/seed_backend webapp/seed_app
	@.venv/bin/mypy --follow-imports=skip --ignore-missing-imports backend/seed_backend/config.py backend/seed_backend/flask_manager.py backend/seed_backend/process_env.py backend/seed_backend/protected_pi.py webapp/seed_app/app.py

verify-android:  ## run JVM tests and debug lint; compile synthetic probe tests (no device)
	@cd android && ./gradlew --no-daemon -PfixtureGuest=true :app:testDebugUnitTest :app:lintDebug \
		:runtime-contract:testDebugUnitTest :runtime-contract:lintDebug \
		:companion-bridge:testDebugUnitTest :companion-bridge:lintDebug \
		:runtime-companion:testDebugUnitTest :runtime-companion:lintDebug \
		:credential-core:testDebugUnitTest :credential-core:lintDebug \
		:credential-probe:compileDebugAndroidTestKotlin :credential-probe:lintDebug \
		:broker-fixture-server:testDebugUnitTest :broker-fixture-server:lintDebug \
		:broker-fixture-client:compileDebugAndroidTestKotlin :broker-fixture-client:lintDebug

.PHONY: clean
clean:  ## clean android build outputs, python caches, logs
	@rm -rf android/app/build android/build android/.gradle android/app/.gradle
	@find backend webapp \( -type d -name __pycache__ -o -type d -name .pytest_cache \) -prune -exec rm -rf {} +
	@rm -f $(BACKEND_LOG) $(BACKEND_PID) $(EMULATOR_LOG) $(EMULATOR_PID)
	@rm -rf .tmp
	@echo ">> Cleaned."

# ---- Install helpers -------------------------------------------------------
# Each prerequisite is independently idempotent: skipping the work
# when the artifact already exists is the whole point. They print
# one line so a new dev can see exactly which step did what.

.PHONY: check-deps
check-deps:
	@command -v java >/dev/null || { \
		echo "!! java not found. Install: sudo apt install openjdk-17-jdk"; exit 1; }
	@command -v curl >/dev/null || { \
		echo "!! curl not found. Install: sudo apt install curl"; exit 1; }
	@command -v unzip >/dev/null || { \
		echo "!! unzip not found. Install: sudo apt install unzip"; exit 1; }
	@command -v file >/dev/null || { \
		echo "!! file not found. Install: sudo apt install file"; exit 1; }
	@[ -e /dev/kvm ] || { \
		echo "!! /dev/kvm not found. The emulator needs KVM."; \
		echo "   On a VM, enable nested virtualization."; \
		echo "   On bare metal: sudo usermod -aG kvm $$USER && newgrp kvm."; \
		exit 1; }

.PHONY: cmdline-tools
cmdline-tools:
	@if [ -x $(SDKMANAGER) ]; then \
		echo ">> cmdline-tools already installed at $(ANDROID_HOME)/cmdline-tools/latest"; \
	else \
		echo ">> Downloading Android cmdline-tools to $(ANDROID_HOME)..."; \
		set -e; \
		mkdir -p $(CURDIR)/.tmp $(ANDROID_HOME)/cmdline-tools; \
		curl -fsSL -o $(CURDIR)/.tmp/commandlinetools.zip $(CMDLINE_TOOLS_URL); \
		unzip -q -o $(CURDIR)/.tmp/commandlinetools.zip -d $(ANDROID_HOME)/cmdline-tools; \
		mv $(ANDROID_HOME)/cmdline-tools/cmdline-tools $(ANDROID_HOME)/cmdline-tools/latest; \
		rm -rf $(CURDIR)/.tmp; \
		echo ">> cmdline-tools installed."; \
	fi

.PHONY: licenses
licenses:
	@echo ">> Accepting SDK licenses (idempotent)..."
	@yes | $(SDKMANAGER) --licenses >/dev/null

.PHONY: sdk-packages
sdk-packages:
	@echo ">> Installing SDK packages (idempotent)..."
	@$(SDKMANAGER) \
		"platform-tools" \
		"platforms;$(ANDROID_PLATFORM)" \
		"build-tools;$(ANDROID_BUILD_TOOLS)" \
		"emulator" \
		"$(SYSTEM_IMAGE)"

.PHONY: avd
avd:
	@mkdir -p $(ANDROID_AVD_HOME)
	@AVD_CFG="$(ANDROID_AVD_HOME)/$(AVD_NAME).avd/config.ini"; \
	expected_sysdir="$(SYSTEM_IMAGE_SYS_DIR)"; \
	if [ -d "$(ANDROID_AVD_HOME)/$(AVD_NAME).avd" ] && \
		! grep -Fqx "image.sysdir.1=$$expected_sysdir" "$$AVD_CFG" 2>/dev/null; then \
		echo ">> Recreating AVD '$(AVD_NAME)' for $(SYSTEM_IMAGE)..."; \
		$(AVDMANAGER) delete avd -n $(AVD_NAME) >/dev/null 2>&1 || true; \
		rm -rf "$(ANDROID_AVD_HOME)/$(AVD_NAME).avd" "$(ANDROID_AVD_HOME)/$(AVD_NAME).ini"; \
	fi; \
	if [ ! -d "$(ANDROID_AVD_HOME)/$(AVD_NAME).avd" ]; then \
		echo ">> Creating AVD '$(AVD_NAME)' at $(ANDROID_AVD_HOME)..."; \
		echo "no" | $(AVDMANAGER) create avd -n $(AVD_NAME) -k "$(SYSTEM_IMAGE)" -d pixel; \
		echo ">> AVD created."; \
	fi
	@# Patch the AVD's GPU mode. `avdmanager create avd -d
	@# pixel` bakes in `hw.gpu.mode = auto`, which resolves
	@# to `host` (Vulkan passthrough) on systems with a
	@# discrete GPU and crashes silently on dual-GPU
	@# hardware. We force `swiftshader` (pure software)
	@# here so the AVD works regardless of host GPU
	@# drivers. Idempotent — running `make avd` again is a
	@# no-op if the values are already correct.
	@AVD_CFG=$(ANDROID_AVD_HOME)/$(AVD_NAME).avd/config.ini; \
	if [ ! -f $$AVD_CFG ]; then \
		echo "!! AVD config not found at $$AVD_CFG"; \
		exit 1; \
	fi; \
	sed -i 's/^hw\.gpu\.enabled = .*/hw.gpu.enabled = yes/' $$AVD_CFG; \
	sed -i 's/^hw\.gpu\.mode = .*/hw.gpu.mode = $(EMULATOR_GPU)/' $$AVD_CFG; \
	echo ">> AVD GPU mode set to '$(EMULATOR_GPU)' (in $$AVD_CFG)."

# Building the Seed Android runtime

Seed supports two direct-native runtime lanes and does not package QEMU:

| Lane | Android ABI | `RUNTIME_ARCH` | Alpine/Docker platform |
|---|---|---|---|
| Local emulator | `x86_64` | `x86_64` | x86_64 / `linux/amd64` |
| Physical phone | `arm64-v8a` | `arm64` | ARM64 / `linux/arm64` |

A runtime build publishes four Android-native PRoot files under
`android/app/src/main/jniLibs/<abi>/`, plus the matching generated
`android/app/src/main/assets/linux/rootfs.tar.gz`. Only one complete ABI and
rootfs are kept at a time; they must always be built together.

## Local x86_64 emulator

On an x86_64 Linux host, use the accelerated Android 34 x86_64 AVD:

```bash
make install                         # installs SDK packages and recreates seed_dev if ABI changed
make runtime RUNTIME_ARCH=x86_64     # explicit, potentially slow Docker build
make run
```

`make run` verifies the four x86_64 libraries before Gradle or emulator startup.
It intentionally does not build the large rootfs implicitly. If it reports a
missing/mismatched runtime, run the printed `make runtime RUNTIME_ARCH=x86_64`
command. If a previous ARM AVD named `seed_dev` exists, `make avd` (or
`make install`) recreates it with the configured x86_64 image.

## ARM64 phone

For a connected ARM64 device, use:

```bash
make run-phone-test DEVICE_ID=<serial>
```

That target validates/builds the ARM64 runtime and then installs the matching
APK. To return to emulator development afterward, rebuild x86_64 before
running `make run`.

## Bundled search tools

Build a **fresh** runtime (`make runtime RUNTIME_ARCH=arm64` for Play) in a
clean checkout before `make release-check`. The generator replaces local assets
and metadata. Do not copy a new build ID onto an old guest. On-device updates
with existing app/config data require preserving Restore; verify upgrades on a
disposable installation, not personal data.

The builder pins the Alpine 3.22.5 image index and installs Alpine v3.22 community
`fd=10.2.0-r0` and `ripgrep=14.1.1-r0` for the target architecture. The original
Pi 0.84.2 `dist/utils/tools-manager.js` must match the pinned SHA-256 before
replacement with `scripts/pi-tools-manager.mjs`. It resolves only executable
`/usr/bin/fd` and `/usr/bin/rg` and reports unavailable rather than downloading
or consulting a per-user cache. This is not a shell sandbox. The `find`, `grep`
and interactive callers use the same `ensureTool` interface. A Pi update requires
reviewing callers, exports and any new downloader paths before refreshing pins.

`make verify-play-tools` requires Python 3.11+ and Node 22.19+; it exercises
missing/helper lookup and synthetic artifacts. The Make release checks stream
the uncompressed guest TAR and compare both helper ELF hashes, executable mode,
the replacement JS bytes and five packaged notices. Old guest images should fail.
The smaller direct Python ZIP-only check does not include that gate unless
`--verify-payload` is supplied. The TAR check is for locally built artifacts,
not untrusted arbitrary archives or a complete provenance scan.

Sources: [fd MIT text](https://github.com/sharkdp/fd/blob/v10.2.0/LICENSE-MIT),
[ripgrep MIT text](https://github.com/BurntSushi/ripgrep/blob/14.1.1/LICENSE-MIT),
[fd Alpine recipe](https://gitlab.alpinelinux.org/alpine/aports/-/tree/6ea9595a6bd16fef380d9c682cb7eba54fc8f432/community/fd),
[ripgrep Alpine recipe](https://gitlab.alpinelinux.org/alpine/aports/-/tree/4e899d119e4c983a938436d6f397a509521225d1/community/ripgrep).
The vendored MIT texts are under `third_party/notices/`. These are not a full
inventory of Rust dependencies or matching-source delivery for the whole app.

## Managed Pi package resolution

`PiRunner` marks only its subprocess environment with `SEED_MANAGED_PI_RPC=1`.
The bundled Pi CLI consumes the marker at entry and, for RPC mode only, passes a
skip callback into the settings-package resolver during pre-trust discovery and
normal reload. Missing npm/Git packages or mismatched npm versions do not prompt
an implicit install. No settings rewrite or global `PI_OFFLINE` is needed. This
is not an execution restriction: [explicit installs](pi-config.md), CLI extension
sources and already installed code are separate paths.

`scripts/patch-pi-rpc.mjs` verifies upstream and patched bytes against
`scripts/pi-rpc-hashes.json`; review both call sites and the unchanged resolver
on a Pi bump. The build runs `scripts/tests/pi-rpc-packages.test.mjs` against the
real modules with networking disabled, synthetic homes and recording installers.
The smaller `make verify-play-tools` suite checks patch and artifact fixtures.

Older extracted guests can keep the unpatched Pi even when Android updates
`pi_runner.py`. Confirm the active guest on disposable data before claiming the
change on upgrade. Never force re-extraction: preserving Restore replaces runtime
files outside its documented preservation boundary. No device upgrade has been
verified by the offline image tests.

## Dormant protected provider

The guest contains only `runtime/provider-broker/package.json` and
`src/{bridge.ts,client.mjs,provider.mjs,request.mjs}` under `/opt/seed/provider-broker`.
The backend includes `seed_backend/protected_pi.py`. `--verify-payload` compares
these files and the Python package initializer with the checkout, checks directory
shape and traversal, rejects competing imports and requires empty mount points
at `/run/seed-broker` and `/home/seed-protected`. Build a fresh guest after changes.
This check covers the packaged files, not a mutable installation after launch.

Neither the app nor its terminal selects this provider. The separate debug probe
binds a private directory, not the socket inode, and uses a fresh Pi home.
See [build measurements and device gates](reports/2026-12-25-protected-guest-delivery.md).

## Pi model catalog updates

The image pins **Pi 0.84.2** and checks **Node >=22.19.0** before npm
installation. Its offline `pi update --help` smoke check requires `--models`;
the image build never runs an authenticated model update.

The protected `POST /control/v1/models/update` runs only `pi update --models`,
using the same app-private `PI_CODING_AGENT_DIR` as terminal, control, and chat.
Pi may refresh catalog caches (`models-store.json`) and OAuth credentials.
Known Pi credential environment variables are available only to this trusted
subprocess; the runtime capability is excluded and stdin/output are discarded.
The subprocess has a 24-second outer deadline, followed by forced process-group
termination/reap on timeout or cancellation. Android's HTTP read timeout must
remain longer (30 seconds). Update and catalog/selection operations serialize;
the dedicated catalog runner is invalidated even after partial failures.

GET catalog refresh stays read-only. Updating never restarts chat agents or
changes the saved selection. Exit zero may be a no-op and does not certify
working provider authentication; errors are generic and never expose output.
Pi 0.84.2's bundled `pi-ai/dist/models.js:getSupportedThinkingLevels` explicitly
permits `max`, like `xhigh`, only with a non-null `thinkingLevelMap` entry. The
backend follows that metadata instead of enabling these levels for all models.

**Source changes do not upgrade an existing phone rootfs.** Explicitly rebuild
the matching runtime, assemble/install its APK, and confirm extraction of the
new build marker. An authenticated openai-codex subscription device must still
verify catalog population separately; offline tests do not establish that.

## Build details

Runtime generation requires Docker with buildx, `curl`, `ar`, `file`,
`readelf`, Python 3, `tar` with xz support, `uv`, and GNU `sha256sum`.
`scripts/runtime-target.sh` pins the Termux PRoot, libtalloc and
libandroid-shmem packages for each ABI, and `scripts/build-runtime.sh` verifies
both package and final ELF checksums. Android packages those executable files
through legacy JNI packaging because Android W^X policy prevents executing a
copy from writable app storage.

The marker `assets/linux/seed_version.json` declares `runtime_format: native`,
format version 3, and `native_arch: arm64|x86_64`. A changed marker causes the
app to re-extract the rootfs. Legacy `guest_arch`/QEMU markers are rejected.

After assembly, verify the selected APK inventory with:

```bash
make check-apk-runtime
```

Generated native files and `rootfs.tar.gz` are Git-ignored. Keep a local marker
change together with its matching generated bundle, and commit it only when
intentionally publishing a runtime update.

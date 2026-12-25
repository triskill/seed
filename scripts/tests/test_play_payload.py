"""Exercise the strict release gate with small, in-memory guest images."""
import hashlib
import importlib.util
import io
from pathlib import Path
import tarfile
import unittest
from unittest.mock import patch
import zipfile

import test_play_artifact as fixtures
from test_play_artifact import SCRIPT, elf

spec = importlib.util.spec_from_file_location('checker', SCRIPT)
checker = importlib.util.module_from_spec(spec)
spec.loader.exec_module(checker)
ROOT = SCRIPT.parents[1]
PI = 'usr/local/lib/node_modules/@earendil-works/pi-coding-agent/'
MANAGER = PI + 'dist/utils/tools-manager.js'
RPC_FILES = {PI + 'dist/' + name: name.encode() for name in (
    'main.js', 'core/resource-loader.js', 'core/package-manager.js')}
RUNNER = 'home/seed/backend/seed_backend/pi_runner.py'
RUNNER_ASSET = 'assets/backend-patches/pi_runner.py'
RUNNER_BYTES = (ROOT / 'backend/seed_backend/pi_runner.py').read_bytes()
BROKER = 'opt/seed/provider-broker/'
BACKEND = 'home/seed/backend/seed_backend/'
PROTECTED = {BROKER + name: (ROOT / 'runtime/provider-broker' / name).read_bytes() for name in (
    'package.json', 'src/bridge.ts', 'src/client.mjs', 'src/provider.mjs', 'src/request.mjs')}
for module in ('protected_pi.py', '__init__.py'):
    PROTECTED[BACKEND + module] = (ROOT / 'backend/seed_backend' / module).read_bytes()
DIRECTORIES = ['opt', 'opt/seed', BROKER.rstrip('/'), BROKER + 'src', 'home', 'home/seed', 'home/seed/backend',
               BACKEND.rstrip('/'), 'run', 'run/seed-broker', 'home/seed-protected']


class PayloadTests(unittest.TestCase):
    setUp = fixtures.ArtifactTests.setUp
    entries = fixtures.ArtifactTests.entries

    def package(self, prefix='', missing='', changed='', nonexec='', duplicate='', truncate=False, version='0.84.2',
                extra='', link='', late_link='', hardlink=''):
        files = {
            'usr/bin/rg': elf(), 'usr/bin/fd': elf(), 'usr/bin/node': elf(), 'usr/bin/python3.12': elf(),
            'home/seed/backend/seed_backend/service.py': b'backend', 'home/seed/app/seed_app/app.py': b'app',
            PI + 'dist/cli.js': b'cli', PI + 'package.json': ('{"name":"@earendil-works/pi-coding-agent","version":"%s"}' % version).encode(),
            MANAGER: (ROOT / 'scripts/pi-tools-manager.mjs').read_bytes(),
            RUNNER: RUNNER_BYTES, **RPC_FILES, **PROTECTED,
        }
        if extra:
            files[extra] = b'unexpected'
        tar = io.BytesIO()
        with tarfile.open(fileobj=tar, mode='w') as archive:
            def addlink(path, kind=tarfile.SYMTYPE):
                info = tarfile.TarInfo(path)
                info.type = kind
                info.linkname = 'usr/bin/node'
                archive.addfile(info)

            for directory in DIRECTORIES:
                if directory not in (missing, link, hardlink):
                    info = tarfile.TarInfo(directory)
                    info.type = tarfile.DIRTYPE
                    info.mode = 0o644 if directory == nonexec else 0o755
                    archive.addfile(info)
            if link:
                addlink(link)
            if hardlink:
                addlink(hardlink, tarfile.LNKTYPE)
            for name, target in [('usr/bin/python3', 'python3.12'), ('usr/local/bin/pi', '../' + PI[10:] + 'dist/cli.js')]:
                if name != missing:
                    info = tarfile.TarInfo(name)
                    info.type = tarfile.SYMTYPE
                    info.linkname = target
                    archive.addfile(info)
            for name in [*files, *([duplicate] if duplicate else [])]:
                if name in (missing, link, hardlink):
                    continue
                data = b'changed' if name == changed else files[name]
                info = tarfile.TarInfo(name)
                info.size = len(data)
                info.mode = 0o644 if name == nonexec else 0o755
                archive.addfile(info, io.BytesIO(data))
            if late_link:
                addlink(late_link)
            end = archive.offset
        with zipfile.ZipFile(self.path, 'w') as z:
            for name, data in self.entries(prefix):
                z.writestr(name, tar.getvalue()[:end if truncate else None] if name.endswith('rootfs.tar') else data)
            if missing != RUNNER_ASSET:
                z.writestr(prefix + RUNNER_ASSET, b'stale' if changed == RUNNER_ASSET else RUNNER_BYTES)
            for rel in ['LICENSE', 'third_party/termux-native/LICENSE.md', 'third_party/termux-native/Apache-2.0.txt',
                        'third_party/notices/fd-MIT.txt', 'third_party/notices/ripgrep-MIT.txt']:
                leaf = Path(rel).name
                if leaf != missing:
                    z.writestr(prefix + 'assets/notices/' + leaf, b'wrong' if leaf == changed else (ROOT / rel).read_bytes())
        # Replace real binary/module pins with hashes of our synthetic fixture bytes.
        digest = hashlib.sha256(elf()).hexdigest()
        rpc = {path: hashlib.sha256(data).hexdigest() for path, data in RPC_FILES.items()}
        with patch.dict(checker.HELPER_HASHES, {'arm64-v8a': {'usr/bin/rg': digest, 'usr/bin/fd': digest}}), \
                patch.dict(checker.RPC_HASHES, rpc):
            return checker.inspect(self.path, 'arm64-v8a', verify_payload=True)

    def test_strict_payload_accepts_apk_and_aab(self):
        for prefix in ['', 'base/']:
            report = self.package(prefix)
            self.assertTrue(report['ok'], report['errors'])

    def test_rejects_missing_stale_and_duplicate_rpc_modules_and_runner(self):
        for prefix in ['', 'base/']:
            for name in [*RPC_FILES, RUNNER, RUNNER_ASSET]:
                for field in ['missing', 'changed', 'duplicate']:
                    if field == 'duplicate' and name == RUNNER_ASSET:
                        continue  # ZIP duplicates are covered by the outer inventory checks.
                    with self.subTest(prefix=prefix, name=name, field=field):
                        self.assertFalse(self.package(prefix, **{field: name})['ok'])

    def test_protected_files_must_match_exactly_once_and_be_regular(self):
        for prefix in ['', 'base/']:
            for name in PROTECTED:
                for field in ('missing', 'changed', 'duplicate', 'link', 'hardlink'):
                    with self.subTest(prefix=prefix, name=name, field=field):
                        self.assertFalse(self.package(prefix, **{field: name})['ok'])

    def test_protected_ancestors_and_mount_points_are_real_directories(self):
        for name in DIRECTORIES:
            for field in ('missing', 'link', 'hardlink', 'late_link', 'nonexec'):
                with self.subTest(name=name, field=field):
                    self.assertFalse(self.package(**{field: name})['ok'])

    def test_rejects_extra_extension_state_and_shadow_modules(self):
        for name in [BROKER + 'src/extension.ts', BROKER + 'test/roles.py', BROKER + 'node_modules/x',
                     BROKER + 'src/bridge.ts/extra', 'opt/seed/node_modules/extra', 'run/seed-broker/bridge.sock',
                     'home/seed-protected/.pi/agent/auth.json', BACKEND + 'protected_pi/__init__.py',
                     BACKEND + 'protected_pi.pyc', BACKEND + 'protected_pi.cpython-312-aarch64-linux-musl.so',
                     BACKEND + '__pycache__/protected_pi.cpython-312.pyc', BACKEND + '__init__.so',
                     BACKEND + '__init__.pyc', BACKEND + '__pycache__/__init__.cpython-312.pyc']:
            with self.subTest(name=name):
                self.assertFalse(self.package(extra=name)['ok'])

    def test_required_guest_entry_points_and_terminator(self):
        for change in [{'missing': 'usr/bin/node'}, {'missing': 'usr/local/bin/pi'}, {'version': '0.85.0'},
                       {'missing': 'home/seed/app/seed_app/app.py'}, {'truncate': True}]:
            with self.subTest(change=change):
                self.assertFalse(self.package(**change)['ok'])

    def test_strict_payload_rejects_stale_runtime_and_notices(self):
        for change in [{'missing': 'usr/bin/rg'}, {'changed': 'usr/bin/fd'}, {'nonexec': 'usr/bin/rg'},
                       {'changed': MANAGER}, {'duplicate': MANAGER}, {'missing': 'LICENSE'}, {'changed': 'fd-MIT.txt'}]:
            with self.subTest(change=change):
                self.assertFalse(self.package(**change)['ok'])

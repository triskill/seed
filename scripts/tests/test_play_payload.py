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


class PayloadTests(unittest.TestCase):
    setUp = fixtures.ArtifactTests.setUp
    entries = fixtures.ArtifactTests.entries

    def package(self, prefix='', missing='', changed='', nonexec='', duplicate='', truncate=False, version='0.84.2'):
        files = {
            'usr/bin/rg': elf(), 'usr/bin/fd': elf(), 'usr/bin/node': elf(), 'usr/bin/python3.12': elf(),
            'bin/bash': elf(), 'usr/bin/curl': elf(),
            'home/seed/backend/seed_backend/service.py': b'backend', 'home/seed/app/seed_app/app.py': b'app',
            PI + 'dist/cli.js': b'cli', PI + 'package.json': ('{"name":"@earendil-works/pi-coding-agent","version":"%s"}' % version).encode(),
            MANAGER: (ROOT / 'scripts/pi-tools-manager.mjs').read_bytes(),
            RUNNER: RUNNER_BYTES, **RPC_FILES,
        }
        tar = io.BytesIO()
        with tarfile.open(fileobj=tar, mode='w') as archive:
            for name, target in [('usr/bin/python3', 'python3.12'), ('usr/local/bin/pi', '../' + PI[10:] + 'dist/cli.js')]:
                if name != missing:
                    info = tarfile.TarInfo(name)
                    info.type = tarfile.SYMTYPE
                    info.linkname = target
                    archive.addfile(info)
            for name in [*files, *([duplicate] if duplicate else [])]:
                if name == missing:
                    continue
                data = b'changed' if name == changed else files[name]
                info = tarfile.TarInfo(name)
                info.size = len(data)
                info.mode = 0o644 if name == nonexec else 0o755
                archive.addfile(info, io.BytesIO(data))
            end = archive.offset
        with zipfile.ZipFile(self.path, 'w') as z:
            for name, data in self.entries(prefix):
                z.writestr(name, tar.getvalue()[:end if truncate else None] if name.endswith('rootfs.tar') else data)
            for module in ('pi_runner.py', 'orchestrator.py', 'service.py', 'provider_failures.py', 'chat.py'):
                asset = 'assets/backend-patches/' + module
                if missing != asset:
                    z.writestr(prefix + asset, b'stale' if changed == asset else (ROOT / 'backend/seed_backend' / module).read_bytes())
            for leaf in ('bash-GPL-3.0.txt', 'curl-COPYING.txt', 'fd-MIT.txt', 'ripgrep-MIT.txt'):
                asset = 'assets/notices/' + leaf
                if leaf != missing:
                    z.writestr(prefix + asset, b'wrong' if leaf == changed else (ROOT / 'android/app/src/main' / asset).read_bytes())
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

    def test_required_guest_entry_points_and_terminator(self):
        for change in [{'missing': 'usr/bin/node'}, {'missing': 'usr/local/bin/pi'}, {'version': '0.85.0'},
                       {'missing': 'home/seed/app/seed_app/app.py'}, {'truncate': True}]:
            with self.subTest(change=change):
                self.assertFalse(self.package(**change)['ok'])

    def test_strict_payload_rejects_stale_runtime_and_notices(self):
        for change in [{'missing': 'usr/bin/rg'}, {'changed': 'usr/bin/fd'}, {'nonexec': 'usr/bin/rg'},
                       {'changed': MANAGER}, {'duplicate': MANAGER}, {'missing': 'bash-GPL-3.0.txt'}, {'changed': 'fd-MIT.txt'},
                       {'nonexec': 'bin/bash'}, {'missing': 'usr/bin/curl'}, {'changed': 'assets/backend-patches/chat.py'},
                       {'missing': 'assets/backend-patches/provider_failures.py'}]:
            with self.subTest(change=change):
                self.assertFalse(self.package(**change)['ok'])

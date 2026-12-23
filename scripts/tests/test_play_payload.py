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


class PayloadTests(unittest.TestCase):
    setUp = fixtures.ArtifactTests.setUp
    entries = fixtures.ArtifactTests.entries

    def package(self, prefix='', missing='', changed='', nonexec='', duplicate='', truncate=False, version='0.84.2'):
        files = {
            'usr/bin/rg': elf(), 'usr/bin/fd': elf(), 'usr/bin/node': elf(), 'usr/bin/python3.12': elf(),
            'home/seed/backend/seed_backend/service.py': b'backend', 'home/seed/app/seed_app/app.py': b'app',
            PI + 'dist/cli.js': b'cli', PI + 'package.json': ('{"name":"@earendil-works/pi-coding-agent","version":"%s"}' % version).encode(),
            MANAGER: (ROOT / 'scripts/pi-tools-manager.mjs').read_bytes(),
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
            for rel in ['LICENSE', 'third_party/termux-native/LICENSE.md', 'third_party/termux-native/Apache-2.0.txt',
                        'third_party/notices/fd-MIT.txt', 'third_party/notices/ripgrep-MIT.txt']:
                leaf = Path(rel).name
                if leaf != missing:
                    z.writestr(prefix + 'assets/notices/' + leaf, b'wrong' if leaf == changed else (ROOT / rel).read_bytes())
        # Real binaries are hash-pinned; substitute the tiny synthetic ELF's hash only.
        digest = hashlib.sha256(elf()).hexdigest()
        with patch.dict(checker.HELPER_HASHES, {'arm64-v8a': {'usr/bin/rg': digest, 'usr/bin/fd': digest}}):
            return checker.inspect(self.path, 'arm64-v8a', verify_payload=True)

    def test_strict_payload_accepts_apk_and_aab(self):
        for prefix in ['', 'base/']:
            report = self.package(prefix)
            self.assertTrue(report['ok'], report['errors'])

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

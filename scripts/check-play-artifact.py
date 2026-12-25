#!/usr/bin/env python3
"""Read-only APK/AAB ZIP inventory and bounded native ELF inspection.

This is preparation, not Google Play approval. --verify-payload also streams
our packaged guest TAR and checks notices without extracting any files.
"""
import argparse
import hashlib
import tarfile
import json
from pathlib import Path, PurePosixPath
import stat
import struct
import zipfile
import zlib
import re
from contextlib import ExitStack

# Local inspector resource guardrails, NOT Google Play size/packaging limits.
ARTIFACT_LIMIT = 2 * 1024 ** 3
DIRECTORY_LIMIT = 32 * 1024 ** 2
ENTRY_LIMIT = 20000
NATIVE_COUNT_LIMIT = 128
NATIVE_TOTAL_LIMIT = 256 * 1024 ** 2
ERROR_LIMIT = 128


class GuardrailError(ValueError):
    pass


def preflight(source, size):
    """Bound central-directory allocation before constructing ZipFile; classic ZIP only."""
    if size > ARTIFACT_LIMIT:
        raise GuardrailError('archive_size_guardrail')
    source.seek(max(0, size - 65557))
    footer = source.read(65557)
    position = footer.rfind(b'PK\x05\x06')
    if position < 0 or position + 22 > len(footer):
        raise GuardrailError('invalid_zip_footer')
    _, disk, directory_disk, disk_count, count, directory_size, offset, comment = struct.unpack_from('<4s4H2IH', footer, position)
    end = size - len(footer) + position
    if position + 22 + comment != len(footer):
        raise GuardrailError('invalid_zip_footer')
    if disk_count == 0xffff or count == 0xffff or directory_size == 0xffffffff or offset == 0xffffffff or footer[max(0, position - 20):position - 16] == b'PK\x06\x07':
        raise GuardrailError('zip64_unsupported')
    if disk or directory_disk or disk_count != count:
        raise GuardrailError('multidisk_unsupported')
    if directory_size > DIRECTORY_LIMIT or count > ENTRY_LIMIT:
        raise GuardrailError('central_directory_guardrail')
    if offset + directory_size != end or directory_size < count * 46:
        raise GuardrailError('invalid_central_directory_bounds')
    source.seek(offset)
    actual_count = 0
    while source.tell() < end:
        if actual_count >= ENTRY_LIMIT:
            raise GuardrailError('central_directory_guardrail')
        header = source.read(46)
        if len(header) != 46 or header[:4] != b'PK\x01\x02':
            raise GuardrailError('invalid_central_directory_record')
        compressed, uncompressed = struct.unpack_from('<II', header, 20)
        name_size, extra_size, comment_size, start_disk = struct.unpack_from('<4H', header, 28)
        local_offset = struct.unpack_from('<I', header, 42)[0]
        if 0xffffffff in (compressed, uncompressed, local_offset) or start_disk == 0xffff:
            raise GuardrailError('zip64_unsupported')
        if start_disk:
            raise GuardrailError('multidisk_unsupported')
        next_record = source.tell() + name_size + extra_size + comment_size
        if next_record > end or local_offset >= offset:
            raise GuardrailError('invalid_central_directory_bounds')
        source.seek(next_record)
        actual_count += 1
    if actual_count != count:
        raise GuardrailError('central_directory_entry_count_mismatch')
    source.seek(0)
    return count


def native_placement(name, is_aab):
    parts = name.split('/')
    if is_aab:
        if len(parts) != 4 or not re.fullmatch(r'[A-Za-z][A-Za-z0-9_]*', parts[0]):
            return None
        parts = parts[1:]
    if len(parts) == 3 and parts[0] == 'lib' and parts[1] and parts[2]:
        return parts[1]
    return None


NATIVE_LIMIT = 64 * 1024 * 1024
METADATA_LIMIT = 64 * 1024
REQUIRED = ('libproot.so', 'libproot-loader.so', 'libtalloc.so', 'libandroid-shmem.so')
ARCH = {'arm64-v8a': ('arm64', 183), 'x86_64': ('x86_64', 62)}
LIMITATIONS = [
    'Local resource guardrails (2 GiB artifact, 32 MiB directory, 20000 entries, 128 native files, 256 MiB native reads) are not Play limits; ZIP64/multidisk archives are unsupported.',
    'Path-only ZIP credential/debris scan: not a complete credential scan or provenance audit.',
    'No manifest identity/protobuf validation, signing validation, or Play approval determination.',
    'Raw ZIP sizes are not Play download/delivery sizes; AAB delivery requires bundletool/Play Console validation.',
    'AAB container asset compression is independent of delivered APK compression: BundleConfig.pb compression globs and delivered APK openFd assets must be verified using bundletool; this checker does not parse BundleConfig.pb.',
    'ELF segment checks do not establish delivered APK ZIP alignment or physical 16 KiB device runtime compatibility.',
]


def inspect_elf(data, machine):
    """Return segment measurements, rejecting malformed or incompatible ELF64."""
    if len(data) < 64 or data[:7] != b'\x7fELF\x02\x01\x01':
        raise ValueError('not a complete little-endian ELF64 header')
    header = struct.unpack_from('<HHIQQQIHHHHHH', data, 16)
    kind, actual_machine, version, _, phoff, _, _, ehsize, phsize, phnum, _, _, _ = header
    if actual_machine != machine or version != 1 or kind not in (2, 3):
        raise ValueError('incompatible ELF architecture/type/version')
    if ehsize != 64 or phsize != 56 or phnum == 0 or phnum == 0xffff or phoff < 64 or phoff + phnum * phsize > len(data):
        raise ValueError('invalid or truncated ELF program header table')
    loads = []
    for index in range(phnum):
        ptype, _, offset, vaddr, _, filesz, memsz, align = struct.unpack_from('<IIQQQQQQ', data, phoff + index * phsize)
        if offset > len(data) or filesz > len(data) - offset:
            raise ValueError('ELF segment exceeds file bounds')
        if ptype == 1:
            if filesz > memsz or vaddr + memsz > 2 ** 64:
                raise ValueError('invalid ELF load segment size')
            if align < 0x4000 or align & (align - 1) or offset % 0x4000 != vaddr % 0x4000 or offset % align != vaddr % align:
                raise ValueError('PT_LOAD not compatible with 16 KiB alignment')
            loads.append({'offset': offset, 'virtual_address': vaddr, 'alignment': align})
    if not loads:
        raise ValueError('ELF has no PT_LOAD segments')
    return loads


# Alpine v3.22 community, fd 10.2.0-r0 and ripgrep 14.1.1-r0. Pin the
# actual ELF bytes, not just filenames or package-manager metadata.
HELPER_HASHES = {
    'arm64-v8a': {
        'usr/bin/fd': 'f4ac5d2461c6d1c56bd8ab2e2144355ea8b1daea9b81f4776d010e386d3068b7',
        'usr/bin/rg': 'a28c48d4c208658b44cd5573b9a8f9792cebd055a862ae14482c5327314d1af1',
    },
    'x86_64': {
        'usr/bin/fd': '64abcc22a122ffd421121c10872cbfe6a7fac08d5408fb93e5769a71fe1de536',
        'usr/bin/rg': '9ac30d3491fc59a82c555378be647459789776362002abf076489f00bf57ce0c',
    },
}
REPO = Path(__file__).resolve().parents[1]
PI = 'usr/local/lib/node_modules/@earendil-works/pi-coding-agent/'
MANAGER = PI + 'dist/utils/tools-manager.js'
RPC_PINS = json.loads((REPO / 'scripts/pi-rpc-hashes.json').read_text(encoding='utf-8'))
RPC_HASHES = {PI + 'dist/' + name: RPC_PINS[name]['after'] for name in (
    'main.js', 'core/resource-loader.js', 'core/package-manager.js')}
RUNNER = REPO / 'backend/seed_backend/pi_runner.py'
BROKER = 'opt/seed/provider-broker/'
BACKEND = 'home/seed/backend/seed_backend/'
PROTECTED_FILES = {BROKER + name: REPO / 'runtime/provider-broker' / name for name in (
    'package.json', 'src/bridge.ts', 'src/client.mjs', 'src/provider.mjs', 'src/request.mjs')}
for module in ('protected_pi.py', '__init__.py'):
    PROTECTED_FILES[BACKEND + module] = REPO / 'backend/seed_backend' / module
# No fixture modules, alternate import roots, preloaded state or live socket in the image.
PRIVATE_TREES = ('opt/seed/', 'run/seed-broker/', 'home/seed-protected/')
PROTECTED_DIRS = {str(parent) for path in [*PROTECTED_FILES, 'run/seed-broker/_', 'home/seed-protected/_']
                  for parent in PurePosixPath(path).parents if str(parent) != '.'}
GUEST_LINKS = {
    'usr/bin/python3': 'python3.12',
    'usr/local/bin/pi': '../lib/node_modules/@earendil-works/pi-coding-agent/dist/cli.js',
}
GUEST_COMMANDS = {'usr/bin/node', 'usr/bin/python3.12', PI + 'dist/cli.js'}
GUEST_FILES = {'home/seed/backend/seed_backend/service.py', 'home/seed/app/seed_app/app.py', PI + 'package.json'}
NOTICES = ('LICENSE', 'third_party/termux-native/LICENSE.md', 'third_party/termux-native/Apache-2.0.txt',
           'third_party/notices/fd-MIT.txt', 'third_party/notices/ripgrep-MIT.txt')


def verify_guest(stream, abi):
    expected = {**HELPER_HASHES[abi], **RPC_HASHES}
    for path, source in PROTECTED_FILES.items():
        expected[path] = hashlib.sha256(source.read_bytes()).hexdigest()
    expected['home/seed/backend/seed_backend/pi_runner.py'] = hashlib.sha256(RUNNER.read_bytes()).hexdigest()
    expected[MANAGER] = hashlib.sha256((REPO / 'scripts/pi-tools-manager.mjs').read_bytes()).hexdigest()
    required = set(expected) | set(GUEST_LINKS) | GUEST_COMMANDS | GUEST_FILES | PROTECTED_DIRS
    seen = set()
    with tarfile.open(fileobj=stream, mode='r|') as archive:
        for count, entry in enumerate(archive, 1):
            archive.members.clear()  # Avoid retaining the entire guest inventory on older Python.
            if count > 200_000 or entry.size < 0 or '..' in entry.name.split('/') or entry.name.startswith('/'):
                raise ValueError('invalid guest archive')
            name = str(PurePosixPath(entry.name))
            if name not in required:
                if (name.startswith(PRIVATE_TREES) or name == BACKEND + 'protected_pi' or
                        name.startswith((BACKEND + 'protected_pi/', BACKEND + 'protected_pi.',
                                         BACKEND + '__init__.', BACKEND + '__pycache__/__init__.',
                                         BACKEND + '__pycache__/protected_pi.')) or
                        (name == BACKEND + '__pycache__' and not entry.isdir())):
                    raise ValueError('unexpected protected guest content')
                continue
            if name in seen:
                raise ValueError('duplicate guest entry')
            seen.add(name)
            if name in PROTECTED_DIRS:
                if not entry.isdir() or entry.size != 0 or not entry.mode & stat.S_IXUSR:
                    raise ValueError('invalid protected directory')
                continue
            if name in GUEST_LINKS:
                if not entry.issym() or entry.linkname != GUEST_LINKS[name]:
                    raise ValueError('unexpected guest command link')
                continue
            if entry.type not in (tarfile.REGTYPE, tarfile.AREGTYPE) or not entry.size:
                raise ValueError('invalid guest file')
            if (name in GUEST_COMMANDS or name in HELPER_HASHES[abi]) and not entry.mode & stat.S_IXUSR:
                raise ValueError('guest command not executable')
            if name in expected:
                if entry.size > 8 * 1024 ** 2:
                    raise ValueError('oversized guest helper')
                with archive.extractfile(entry) as source:
                    if hashlib.sha256(source.read()).hexdigest() != expected[name]:
                        raise ValueError('unexpected guest helper bytes')
            elif name == PI + 'package.json':
                with archive.extractfile(entry) as source:
                    if entry.size > METADATA_LIMIT:
                        raise ValueError('oversized Pi metadata')
                    package = json.load(source)
                if not isinstance(package, dict) or package.get('name') != '@earendil-works/pi-coding-agent' or package.get('version') != '0.84.2':
                    raise ValueError('unexpected Pi version')
        if seen != required:
            raise ValueError('missing guest entry')
        # tarfile tolerates EOF after a whole member. Docker exports must have
        # both zero blocks followed only by optional zero padding. Read to CRC.
        stream.seek(archive.offset)
        if stream.read(1024) != bytes(1024):
            raise ValueError('missing guest TAR terminator')
        while padding := stream.read(1024 ** 2):
            if padding.strip(b'\0'):
                raise ValueError('unexpected trailing guest data')


def inspect(path, abi, verify_payload=False):
    report = {'ok': False, 'artifact_bytes': None, 'format': None, 'expected_abi': abi,
              'abis': [], 'rootfs': None, 'runtime_metadata': None, 'native_libraries': [], 'errors': [], 'limitations': LIMITATIONS}

    def fail(code, entry=None):
        item = {'code': code}
        if entry is not None:
            item['entry'] = entry[:512]
        if len(report['errors']) < ERROR_LIMIT:
            report['errors'].append(item)
            return item
        return None

    def asset_measurement(info):
        return {'bytes': info.file_size, 'compressed_bytes': info.compress_size,
                'compression_method': info.compress_type,
                'compression_ratio': info.file_size / info.compress_size if info.compress_size else None}

    def check_asset_compression(info, is_aab):
        if info.flag_bits & 1:
            fail('runtime_asset_must_be_unencrypted', info.filename)
        if is_aab:
            if info.compress_type not in (zipfile.ZIP_STORED, zipfile.ZIP_DEFLATED):
                fail('unsupported_aab_asset_compression', info.filename)
        elif info.compress_type != zipfile.ZIP_STORED or info.file_size != info.compress_size:
            fail('apk_runtime_asset_must_be_zip_stored_for_openFd', info.filename)

    def bounded_read(z, info, limit):
        if info.file_size > limit:
            raise ValueError('entry exceeds bounded read limit')
        with z.open(info) as source:
            data = source.read(limit + 1)
        if len(data) > limit or len(data) != info.file_size:
            raise ValueError('invalid entry size')
        return data

    try:
        with ExitStack() as stack:
            source = stack.enter_context(path.open('rb'))
            source.seek(0, 2)
            report['artifact_bytes'] = source.tell()
            expected_entries = preflight(source, report['artifact_bytes'])
            z = stack.enter_context(zipfile.ZipFile(source))
            infos = z.infolist()
            if len(infos) != expected_entries or len(infos) > ENTRY_LIMIT:
                raise GuardrailError('central_directory_entry_count_mismatch')
            names = [i.filename for i in infos]
            prefix = 'base/' if any(n.startswith('base/') for n in names) else ''
            report['format'] = 'AAB' if prefix else 'APK'
            native_infos = [i for i in infos if native_placement(i.filename, bool(prefix)) is not None]
            if len(native_infos) > NATIVE_COUNT_LIMIT:
                raise GuardrailError('native_count_guardrail')
            if sum(i.file_size for i in native_infos) > NATIVE_TOTAL_LIMIT:
                raise GuardrailError('native_read_budget_guardrail')
            by_name = {}
            abis = set()
            for info in infos:
                name = info.filename
                parts = name.rstrip('/').split('/')
                if name in by_name:
                    fail('duplicate_entry', name)
                by_name[name] = info
                if '\x00' in info.orig_filename or name.startswith('/') or '\\' in name or any(p in ('', '.', '..') for p in parts) or (parts and ':' in parts[0]):
                    fail('unsafe_archive_path', name)
                if info.create_system == 3 and stat.S_ISLNK(info.external_attr >> 16):
                    fail('symlink_entry', name)
                leaf = PurePosixPath(name).name.lower()
                if leaf in ('.env', 'auth.json') or leaf.endswith(('.keystore', '.jks', '.p12')):
                    fail('credential_path', name)
                if leaf in ('rootfs.tar.gz', 'proot', 'qemu-aarch64', 'qemu-x86_64') and '/assets/linux/' in '/' + name:
                    fail('legacy_runtime_asset', name)
                if leaf in ('.ds_store',) or '__MACOSX' in parts or '.git' in parts:
                    fail('build_debris_path', name)
                native_abi = native_placement(name, bool(prefix))
                if native_abi is not None:
                    abis.add(native_abi)
                if native_abi is not None:
                    measurement = {'entry': name[:512], 'bytes': info.file_size}
                    report['native_libraries'].append(measurement)
                    try:
                        measurement['load_segments'] = inspect_elf(bounded_read(z, info, NATIVE_LIMIT), ARCH[abi][1])
                    except ValueError as error:
                        finding = fail('invalid_native_elf_or_alignment', name)
                        if finding is not None:
                            finding['reason'] = str(error)
                    except (OSError, RuntimeError, zipfile.BadZipFile, EOFError, NotImplementedError, zlib.error):
                        fail('unreadable_native_entry', name)
            report['abis'] = sorted(abis)
            if abis != {abi}:
                fail('expected_exactly_one_abi')
            for library in REQUIRED:
                name = prefix + 'lib/' + abi + '/' + library
                if name not in by_name:
                    fail('missing_required_library', name)
            root_name = prefix + 'assets/linux/rootfs.tar'
            root = by_name.get(root_name)
            if root is None:
                fail('missing_rootfs_asset')
            else:
                report['rootfs'] = asset_measurement(root)
                mode = root.external_attr >> 16
                if root.file_size <= 0 or root.is_dir() or (stat.S_IFMT(mode) and not stat.S_ISREG(mode)):
                    fail('rootfs_must_be_nonempty_regular_file', root_name)
                check_asset_compression(root, bool(prefix))
                if verify_payload:
                    try:
                        if root.file_size > 1024 ** 3:
                            raise ValueError('guest size guardrail')
                        with z.open(root) as guest:
                            verify_guest(guest, abi)
                    except (tarfile.TarError, ValueError, OverflowError, RecursionError):
                        fail('invalid_guest_or_stale_pi_payload_rebuild_runtime', root_name)
            if verify_payload:
                # BackendPatchInstaller replaces the guest runner at startup.
                name = prefix + 'assets/backend-patches/pi_runner.py'
                if name not in by_name or bounded_read(z, by_name[name], METADATA_LIMIT) != RUNNER.read_bytes():
                    fail('missing_or_changed_pi_runner_patch', name)
                for relative in NOTICES:
                    name = prefix + 'assets/notices/' + Path(relative).name
                    if name not in by_name or bounded_read(z, by_name[name], METADATA_LIMIT) != (REPO / relative).read_bytes():
                        fail('missing_or_changed_notice', name)
            metadata_name = prefix + 'assets/linux/seed_version.json'
            metadata = by_name.get(metadata_name)
            if metadata is None:
                fail('missing_runtime_metadata')
            else:
                report['runtime_metadata'] = asset_measurement(metadata)
                check_asset_compression(metadata, bool(prefix))
                try:
                    value = json.loads(bounded_read(z, metadata, METADATA_LIMIT))
                    if not isinstance(value, dict) or value.get('runtime_format') != 'native' or type(value.get('runtime_format_version')) is not int or value['runtime_format_version'] != 3 or value.get('native_arch') != ARCH[abi][0] or 'guest_arch' in value or not all(isinstance(value.get(k), str) and value[k] for k in ('seed_version', 'build_id')):
                        raise ValueError('incompatible metadata')
                except (ValueError, UnicodeError, OSError, RuntimeError, zipfile.BadZipFile, EOFError, NotImplementedError, zlib.error):
                    fail('invalid_runtime_metadata', metadata_name)
    except GuardrailError as error:
        fail(str(error))
    except (OSError, ValueError, RuntimeError, zipfile.BadZipFile, EOFError, NotImplementedError, zlib.error):
        fail('unreadable_or_corrupt_archive')
    report['ok'] = not report['errors']
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__, epilog=' '.join(LIMITATIONS))
    parser.add_argument('path', type=Path)
    parser.add_argument('--expected-abi', choices=tuple(ARCH), required=True)
    parser.add_argument('--verify-payload', action='store_true', help='require bundled Pi helpers, RPC patch, runner and matching license assets')
    parser.add_argument('--json', action='store_true', help='emit structured measurements and findings')
    args = parser.parse_args()
    report = inspect(args.path, args.expected_abi, args.verify_payload)
    report['payload_check_requested'] = args.verify_payload
    if args.json:
        print(json.dumps(report, indent=2))
    else:
        label = 'Native inventory, Pi helpers, RPC payload and notices' if args.verify_payload else 'Native inventory only'
        print(label + ': ' + ('PASS' if report['ok'] else 'FAIL'))
        print('Raw artifact bytes: ' + str(report['artifact_bytes']))
        for error in report['errors']:
            print(json.dumps(error))
        for limitation in LIMITATIONS:
            print(limitation)
    return 0 if report['ok'] else 1


if __name__ == '__main__':
    raise SystemExit(main())

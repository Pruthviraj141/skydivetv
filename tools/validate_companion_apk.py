"""Run only in CI, using the runner's Android SDK. Validate the exact uploaded APK."""
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import zipfile
import xml.etree.ElementTree as ET

apk = Path(sys.argv[1])
expected_min = int(sys.argv[2])
report_dir = Path(sys.argv[3])
report_dir.mkdir(parents=True, exist_ok=True)
sdk = Path(os.environ['ANDROID_HOME'])
build_tools = sdk / 'build-tools' / '35.0.0'
analyzer = sdk / 'cmdline-tools' / 'latest' / 'bin' / 'apkanalyzer'
if not analyzer.exists():
    analyzer = next(sdk.glob('cmdline-tools/*/bin/apkanalyzer'))

def run(name, args):
    result = subprocess.run([str(a) for a in args], text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    (report_dir / name).write_text(result.stdout)
    if result.returncode:
        raise RuntimeError(f'{name}: {result.stdout[-3000:]}')
    return result.stdout

with zipfile.ZipFile(apk) as archive:
    assert archive.testzip() is None, 'Corrupt ZIP entry'
    assert {'AndroidManifest.xml', 'classes.dex', 'resources.arsc'} <= set(archive.namelist())
    native = [n for n in archive.namelist() if n.startswith('lib/') and n.endswith('.so')]
    assert not native, f'Unexpected native ABI restriction: {native}'

badging = run('badging.txt', [build_tools / 'aapt', 'dump', 'badging', apk])
manifest = run('manifest.xml', [analyzer, 'manifest', 'print', apk])
run('manifest-tree.txt', [build_tools / 'aapt2', 'dump', 'xmltree', apk, '--file', 'AndroidManifest.xml'])
run('zipalign.txt', [build_tools / 'zipalign', '-c', '-v', '4', apk])
signatures = run('signatures.txt', [build_tools / 'apksigner', 'verify', '--verbose', '--print-certs', '--min-sdk-version', str(expected_min), apk])
root = ET.fromstring(manifest)
a = '{http://schemas.android.com/apk/res/android}'
assert root.attrib['package'] == 'com.pruthvi.skydivetv.companion'
assert 'split' not in root.attrib and root.attrib.get(a+'isSplitRequired') != 'true', 'Not standalone'
uses = root.find('uses-sdk')
assert int(uses.attrib[a+'minSdkVersion']) == expected_min
assert int(uses.attrib[a+'targetSdkVersion']) == 35
assert 'android.intent.category.LEANBACK_LAUNCHER' in manifest
for feature in root.findall('uses-feature'):
    name = feature.attrib.get(a+'name', '')
    if name.startswith('android.hardware.'):
        assert feature.attrib.get(a+'required') == 'false', f'Required hardware: {name}'
assert 'Verified using v2 scheme (APK Signature Scheme v2): true' in signatures
if expected_min == 26:
    # Android 8+ verifies v2 and apksigner may skip v1 there. Check the
    # explicitly enabled JAR signature separately using the v1-only verifier.
    jar = run('signatures-v1.txt', [build_tools / 'apksigner', 'verify', '--verbose', '--min-sdk-version', '23', '--max-sdk-version', '23', apk])
    assert 'Verified using v1 scheme (JAR signing): true' in jar
report = dict(file=apk.name, bytes=apk.stat().st_size, sha256=hashlib.sha256(apk.read_bytes()).hexdigest(),
              package=root.attrib['package'], minSdk=expected_min, targetSdk=35, standalone=True,
              nativeLibraries=native, architectures='ABI independent DEX; includes ARMv7 and ARM64 devices',
              signatureVerified=True, zipIntegrity='PASS')
(report_dir / 'summary.json').write_text(json.dumps(report, indent=2))
print(json.dumps(report, indent=2))

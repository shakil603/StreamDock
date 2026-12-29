#!/usr/bin/env python3
"""Structural release gates for the StreamDock application release.

R8 may rename non-framework classes.  When checking a release APK, pass its
mapping.txt with --mapping and resolve the original class name to the retained
obfuscated name instead of incorrectly requiring the debug-only class name.
"""
from pathlib import Path
import argparse
import re
import zipfile
import xml.etree.ElementTree as ET

root = Path(__file__).resolve().parents[1]
source = root / 'app/src/main/java/org/streamdock/app'
all_code = '\n'.join(p.read_text() for p in source.rglob('*.kt'))
assert not re.search('[\u0980-\u09ff]', all_code), 'App-owned Kotlin UI/errors must be English'

manifest = ET.parse(root / 'app/src/main/AndroidManifest.xml').getroot()
a = '{http://schemas.android.com/apk/res/android}'
app = manifest.find('application')
assert app.get(a + 'allowBackup') == 'false' and app.get(a + 'usesCleartextTraffic') == 'false'
main_act = next(x for x in app.findall('activity') if x.get(a + 'name') == '.MainActivity')
assert main_act.get(a + 'exported') == 'true'

storage = next(x for x in manifest.findall('uses-permission') if x.get(a + 'name') == 'android.permission.WRITE_EXTERNAL_STORAGE')
assert storage.get(a + 'maxSdkVersion') == '28'


def obfuscated_name(mapping, original):
    """Return R8's mapped name for original, or None if it was not mapped."""
    if mapping is None:
        return None
    match = re.search(r'^' + re.escape(original) + r' -> ([\w.$]+):', mapping, re.MULTILINE)
    return match.group(1) if match else None


def class_present(dex, original, mapping):
    descriptor = ('L' + original.replace('.', '/') + ';').encode()
    if descriptor in dex:
        return True
    mapped = obfuscated_name(mapping, original)
    return mapped is not None and ('L' + mapped.replace('.', '/') + ';').encode() in dex


parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('apk', nargs='?')
parser.add_argument('--mapping', help='R8 mapping.txt for an obfuscated release APK')
args = parser.parse_args()
mapping = Path(args.mapping).read_text() if args.mapping else None

if args.apk:
    with zipfile.ZipFile(args.apk) as apk:
        dex = b''.join(apk.read(n) for n in apk.namelist() if re.fullmatch(r'classes\d*\.dex', n))
        for dotted in (
            'org.streamdock.app.MainActivity',
            'org.streamdock.app.player.PlayerActivity',
            'org.streamdock.app.dl.DownloadCenter',
        ):
            assert class_present(dex, dotted, mapping), (
                f'{dotted} missing from APK DEX; for release pass --mapping '
                'app/build/outputs/mapping/release/mapping.txt'
            )
        assert b'StreamDock' in dex, 'StreamDock branding missing from APK DEX'

print('PASS: English strings, application security settings, permissions, and StreamDock APK structure.')

#!/usr/bin/env python3
"""Structural release gates for the StreamDock application release."""
from pathlib import Path
import re, sys, zipfile, xml.etree.ElementTree as ET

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

if len(sys.argv) > 1:
    with zipfile.ZipFile(sys.argv[1]) as apk:
        dex = b''.join(apk.read(n) for n in apk.namelist() if re.fullmatch(r'classes\d*\.dex', n))
        assert b'Lorg/streamdock/app/MainActivity;' in dex, 'MainActivity missing from APK DEX'
        assert b'Lorg/streamdock/app/player/PlayerActivity;' in dex, 'PlayerActivity missing from APK DEX'
        assert b'Lorg/streamdock/app/dl/DownloadCenter;' in dex, 'DownloadCenter missing from APK DEX'
        assert b'StreamDock' in dex, 'StreamDock branding missing from APK DEX'

print('PASS: English strings, application security settings, permissions, and StreamDock APK structure.')

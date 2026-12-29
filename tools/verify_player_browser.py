#!/usr/bin/env python3
"""Static gates for the unified player and StreamDock downloads architecture.

These checks read sources (and, when an APK path is passed, the DEX/resources).
They do not emulate playback, notifications or browsing on a device.
"""
from pathlib import Path
import re
import sys
import zipfile

root = Path(__file__).resolve().parents[1]
source = root / 'app/src/main/java/org/streamdock/app'

# ---------------------------------------------------------------- unified player
player = (source / 'player' / 'PlayerActivity.kt').read_text()
service = (source / 'player' / 'PlaybackService.kt').read_text()
assert 'class PlayerActivity' in player
for feature in [
    'MediaController',                       # one engine, attached by the screen
    'setTrackTypeDisabled(C.TRACK_TYPE_VIDEO',  # audio-only mode
    'REPEAT_MODE_ONE', 'REPEAT_MODE_ALL',    # repeat
    'setPlaybackSpeed',                      # speed
    'seekToNextMediaItem', 'seekToPreviousMediaItem',  # queue navigation
    'currentPosition - 10_000', 'currentPosition + 10_000',  # ±10s
    'screenBrightness',                      # brightness gesture
    'STREAM_MUSIC',                          # volume gesture
    'SCREEN_ORIENTATION_SENSOR_LANDSCAPE',      # rotate
    'POST_NOTIFICATIONS',                    # runtime notice permission on 33+
]:
    assert feature in player, f'player lost: {feature}'

assert 'class PlaybackService : MediaSessionService' in service, 'background playback service missing'
for feature in ['MediaSession', 'setHandleAudioBecomingNoisy', 'setWakeMode', 'ACTION_STOP',
                'startForeground', 'FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK', 'MergingMediaSource']:
    assert feature in service, f'playback service lost: {feature}'

manifest = (root / 'app/src/main/AndroidManifest.xml').read_text()
assert 'android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK' in manifest
assert 'android:name=".player.PlaybackService"' in manifest
assert 'android:foregroundServiceType="mediaPlayback"' in manifest
assert 'android:name=".player.PlayerActivity"' in manifest
assert 'androidx.media3.session.MediaSessionService' in manifest, 'PlaybackService must declare the media3 MediaSessionService intent action'
assert 'runCatching' in player and 'SessionToken' in player, 'SessionToken resolution must never crash the player screen'

# Playback must live in the service: no private ExoPlayer left in MainActivity.
assert 'ExoPlayer.Builder' not in (source / 'MainActivity.kt').read_text()
assert 'player.PlayerActivity.start' in (source / 'MainActivity.kt').read_text()

# ---------------------------------------------------------------- real site icons
icons = (source / 'SiteIcons.kt').read_text()
for feature in ['assets.open("sites/', '/favicon.ico', '/apple-touch-icon.png',
                'icons.duckduckgo.com', 'BitmapShader']:
    assert feature in icons, f'favicon system lost: {feature}'
assets = root / 'app/src/main/assets/sites'
assert (assets / 'youtube.com.png').exists() and (assets / 'soundcloud.com.png').exists()

# ---------------------------------------------------------------- downloads
dl = (source / 'dl' / 'DownloadCenter.kt').read_text()
main = (source / 'MainActivity.kt').read_text()
assert 'export(context, item)' in dl
assert 'Play' in main and 'DownloadCenter' in main

if len(sys.argv) > 1:
    with zipfile.ZipFile(sys.argv[1]) as apk:
        names = '\n'.join(apk.namelist())
        for asset in ['assets/sites/youtube.com.png', 'assets/sites/soundcloud.com.png']:
            assert asset in names, f'{asset} not packaged'
        dex = b''.join(apk.read(n) for n in apk.namelist() if re.fullmatch(r'classes\d*\.dex', n))
        for cls in [b'Lorg/streamdock/app/player/PlayerActivity;',
                    b'Lorg/streamdock/app/player/PlaybackService;',
                    b'Lorg/streamdock/app/SiteIcons;']:
            assert cls in dex, cls
        assert b'MediaSessionService' in dex or b'androidx/media3/session/MediaSessionService' in dex

print('PASS: unified player (audio-only + full controls), background playback service, real site icons, StreamDock downloads & player library.')

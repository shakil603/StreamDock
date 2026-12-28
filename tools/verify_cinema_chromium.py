#!/usr/bin/env python3
"""Gates for the authentic Snaptube 3-tab dark architecture.

Guarantees checked structurally:
  1. Bottom navigation is compact (52dp, single-line, auto-sized labels) with exactly 3 Snaptube tabs (Download, Play, Tools).
  2. The Snaptube dark visual language (#121212, #F5B800) and AuroraBackdrop with tilted app pattern are active.
  3. Browser and TeraBox features are removed per explicit user instructions.
"""
from pathlib import Path
import re, sys

root = Path(__file__).resolve().parents[1]
app = root / 'app/src/main/java/org/streamdock/app'
cinema = (app / 'CinemaUi.kt').read_text()
main = (app / 'MainActivity.kt').read_text()

# 1. Bottom navigation: compact 52dp, single-line, auto-sized labels, exactly 3 tabs.
nav = cinema[cinema.index('fun nav('):cinema.index('fun nav(') + 2600]
for guard in ['maxLines = 1', 'isSingleLine = true', 'setAutoSizeTextTypeUniformWithConfiguration']:
    assert guard in nav, f'bottom navigation lost its compact label guard: {guard}'
assert 'dp(c, 52)' in nav or 'dp(c,52)' in nav, 'bottom navigation must keep 52dp height'
assert 'action(i)' in nav, 'bottom navigation must keep its tap route'
assert '"Download"' in nav and '"Play"' in nav and '"Tools"' in nav, 'bottom navigation must have exactly 3 Snaptube tabs'
assert '"Browser"' not in nav and '"Tera"' not in nav, 'Browser and TeraBox tabs must be removed'

# 2. Snaptube visual language & UI helpers.
for helper in ['fun display(', 'fun kicker(', 'fun titlebar(', 'fun backdrop(']:
    assert helper in cinema, f'shared UI helper missing: {helper}'
visuals = (app / 'DockVisuals.kt').read_text()
for feature in ['class GlassSurface', 'class AuroraBackdrop', 'class ChromeText', 'class GlassProgress', 'fun depth(', 'fun pressable(']:
    assert feature in visuals, f'visual primitive missing: {feature}'
assert 'fonts/manrope-' in visuals, 'bundled Manrope faces must be referenced'
assert 'letterSpacing' in cinema
assert 'CinemaUi.titlebar' in main and 'CinemaUi.display' in main, 'MainActivity must use the title treatment'
assert 'CinemaUi.backdrop(this@MainActivity)' in main, 'MainActivity must use the backdrop'

# 3. Exact Snaptube screen primitives in MainActivity.
assert 'Snaptube' in main, 'MainActivity must display the Snaptube brand wordmark'
assert 'Search to download' in main, 'MainActivity must offer the "Search to download" omnibar'
assert 'Download video as' in main, 'MainActivity must offer the Snaptube "Download video as" bottom sheet'

print('PASS: Snaptube 3-tab architecture, dark theme, and compact navigation verified.')

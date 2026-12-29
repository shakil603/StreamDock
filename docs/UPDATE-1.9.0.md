# StreamDock 1.9.0 — engine boundary, in-app problem reports, and fixes

## Engine rule (hard boundary)

- **YouTube → NewPipe only.** Analysis (`ExtractorRepository`) and downloads
  (`TransferWorker`) both route through the single decision in
  `EngineRouter.engineFor(url)`. If NewPipe cannot read a YouTube link, the
  operation fails with a report — it never silently switches to yt-dlp.
- **Every other platform → yt-dlp (the bundled Python library) only.**
  NewPipe is never invoked for Facebook, Instagram, TikTok, X, SoundCloud,
  Vimeo, Dailymotion, TeraBox-style links, or any other site — even for
  services NewPipe also supports. The YouTube-specific
  `--extractor-args youtube:player_client=…` was removed from the yt-dlp
  path because that path no longer handles YouTube.
- Routing hosts: `youtube.com` (any subdomain), `youtu.be`,
  `youtube-nocookie.com`, `googlevideo.com`. Look-alike hosts such as
  `notyoutube.com` or `youtube.com.evil.example` correctly route to yt-dlp.
  Covered by `EngineRouterTest`.

## In-app problem reports (copyable)

- Every failure path now saves a **problem report inside the app**:
  link analysis, YouTube search, transfers (`TransferWorker`), and in-app
  downloads (`DownloadCenter` items).
- The report shows app version, device, Android/API level, ABI, which engine
  owned the link, what failed, the exception chain, and the recent app log.
  Raw stream/page URLs and secrets (tokens, cookies, authorization headers)
  are redacted automatically by `DiagnosticText`.
- Where to find it:
  - a popup right after a failed link/search with a **Copy report** button,
  - **Copy report** on the failed transfer card (Play tab),
  - **Copy problem report** on a failed download item,
  - **Tools → Problem Report**: View / Copy / Share at any time.
- Reports never leave the device unless the user copies/shares them.

## Bugs fixed

1. **Text search was broken.** Typing a phrase sent `ytsearch:<phrase>` into
   URL validation, which always rejected it. Plain text is now a real YouTube
   search through NewPipe (`SearchInfo`), and bare domains like
   `youtube.com/watch?v=…` typed without a scheme are normalized to HTTPS.
2. **Silent engine cross-over.** Analysis used NewPipe for *every* site and
   silently fell back to yt-dlp (including for YouTube downloads). Both
   directions of that cross-over are removed; see the engine rule above.
3. **Fake download options.** The "Download video as" sheet showed invented
   qualities and file sizes (360p/720p/1080p, "3.1 MB", …) regardless of the
   source. Options are now built only from the streams the engine actually
   returned, with no invented sizes, and the sheet scrolls on small screens.
4. **"Play" after a finished transfer never worked.** The success handler read
   the destination from the already-cleared request data; it now reads the
   worker's output data, so Play/Open work after a download completes.
5. **Download controls were unreachable.** In-app download items could be
   paused/resumed/restarted/cancelled in `DownloadCenter` but the UI offered
   no buttons. Pause / Resume / Restart / Cancel / Delete are now shown per
   item, together with its note and (on failure) its error.
6. **Wrong branding.** The app labelled itself "Snaptube" (launcher label,
   home wordmark, About card) although the project is StreamDock. All user-
   visible branding is now **StreamDock**, and the structural release gates
   in `tools/` assert the StreamDock name.
7. `updating` guard in link analysis was never reset, which could freeze
   further analyses after the first one; it is now reset in `finally`.

## Notes

- Version: `versionName 1.9.0`, `versionCode 37`.
- `backend/terabox-api` remains an optional, self-hosted resolver that the
  current app build does not call; it is untouched.
- New tests: `EngineRouterTest` (routing, bare-URL handling, report
  redaction). Existing JVM suites are unchanged.

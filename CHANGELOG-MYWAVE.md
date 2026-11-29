# MyWave changes

## 0.1.14 alpha — 2026-11-28

- Allow Octo features when the server's self-signed certificate option is enabled.
  This disables certificate and hostname verification for requests to that server.

## 0.1.4 alpha — 2026-10-14

- Tap audio tracks in search, collections and downloads to play the displayed list from that position without opening the full player. Checkboxes remain separate bulk actions.
- Add the current song to a chosen writable playlist from the player or a track's long-press menu, preserving existing entries and their order. Exclude read-only/generated lists and Octo request/removal actions.
- Show songs before artists/albums in search; add a useful initial prompt and reliably stop the loading indicator.
- Remove duplicate primary destinations from the drawer, clarify offline actions and stop/exit wording, and hide redundant cache actions.
- Keep landscape transport controls visible while scrolling metadata; enlarge small touch targets and shorten the navigation label.
- Make mini-player artwork and text consistently open the player; update its metadata on the UI thread independently of artwork loading.
- Preserve collection layout choices, respect theme/language in upload, and disable unavailable home actions with useful status text.
- Isolate media-item metadata caches by server/account profile, preventing tracks with the same ID from inheriting another profile's metadata.
- Signed release checked on API22 and API33 emulators; 363 app/API tests passed and release lint passed. Physical-device acceptance remains deferred.

## 0.1.3 alpha — 2026-10-14

- Playlist row playback keeps the playlist screen open; tap the mini-player to open full controls.
- Refreshed home with a purple/cyan orbital hero and grouped quick cards in both orientations.
- Compact rounded mini-player with cover art, clearer metadata and accessible play/pause label.
- Darker background, coordinated accent colors and selected navigation pills.

## 0.1.2 alpha — 2026-10-14

- Tapping a playlist track immediately replaces the queue with the displayed
  playlist and plays from that exact occurrence, in order. Search uses the filtered list.
- Checkboxes retain bulk selection; selected tracks do not restrict row-tap playback.
- Cancel stale deferred shuffle playback when clearing the queue or playing an explicit index.
- Avoid a search callback crash when leaving a filtered playlist for the player.

## 0.1.1 alpha — 2026-10-14

- Bundled the official Media3 FLAC software decoder for Android devices without
  a platform FLAC MediaCodec, including API22. The APK includes all four target ABIs;
  native code is built from licensed source with pinned NDK/libFLAC versions.
- FLAC verification now checks decoded PCM and actual emulator audio output,
  rather than relying on player position and state alone.

## 0.1.0 alpha — 2026-10-14

- Original MyWave home, purple dark styling, portrait/landscape navigation and car mode.
- Playlist Unicode search with debounce and explicit filtered playback actions.
- Octo capabilities and session-based individual-track radio with durable queue,
  cursor, feedback outbox, offline restoration and background refill.
- Storage Access Framework MP3/FLAC upload, streaming HTTP request, foreground
  notification, progress and cancellation.
- MyWave application ID and original vector graphics; pinned API 21-compatible
  playback dependencies and retained GPLv3 attribution.
- Removed false SD-card warnings during streaming; downloads, media-ejection handling
  and widgets use the selected cache storage. Playback failures now show an error.

Companion server adds durable per-user wave sessions, post-ranking, idempotent
cursor/feedback and opt-in validated audio uploads. Real-device acceptance is
deferred by the project owner.

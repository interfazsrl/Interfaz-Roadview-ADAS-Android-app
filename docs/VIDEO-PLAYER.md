# Video controls

RoadView 0.4.6 separates the video controls from the application menu.

![Paused player showing the larger seek handle and play icon](images/player-0.4.6.png)

This emulator screenshot shows the controls while paused; its performance
counters are not a physical-device benchmark.

- Drag the large round handle to seek. Its visible diameter is 28 dp and its touch area is 56 dp high.
- Use the play/pause icon to start or stop playback.
- Tap the video once to show or hide the player controls. They hide after five seconds without interaction. The RoadView menu and source buttons remain available.
- Double-tap the left or right half to go back or forward five seconds.
- Hold the left half to rewind; hold the right half to fast-forward. Release to return to the previous paused/playing state.

Seeking a paused video keeps it paused. Scrubbing during playback resumes playback at the chosen position. Seeking cannot go before the start or beyond the end.

The forward hold requests 4x playback; the rewind hold requests 6x through repeated, coalesced seeks. Actual throughput depends on decoding and inference speed. Rewind does not queue a backlog of frames. A seek clears temporal detection state so results from a previous location do not remain on screen.

## Development validation

`PlayerInstrumentation` exercises Android touch dispatch and the actual decoder on the dedicated Android 33 x86_64 emulator at 1280x720. It checks scrubbing, pause/play, double taps, holds, visibility and clip boundaries. The test APK is separate from the release APK.

These are local integration checks, not a physical CC4 or OnePlus performance result. The application still plays video only; it does not add an audio playback path.

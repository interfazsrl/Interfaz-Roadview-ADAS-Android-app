# Video controls

Tap the video to show or hide playback controls. When the interface has faded out, tap once to bring it back.

![RoadView 0.4.9 paused with seek handle, play icon and playback speed arrows](images/player-speed-0.4.9.png)

The screenshots show local playback in the Android emulator. Performance counters vary by device.

- Drag the large round handle to seek. Its visible diameter is 28 dp and its touch area is 56 dp high.
- Use the play/pause icon to [start playback](images/player-0.4.9.png) or pause it.
- At the right end, use the up arrow to increase speed and the down arrow to decrease it. The selected speed appears beside the arrows and is remembered when reopening a video. Steps are 0.1, 0.25, 0.5, 0.75, 1, 1.25, 1.5, 2, 3 and 4x.
- In the 0.5.0 preview, the camera and video controls hide after five seconds without interaction. Menus and editors stay open. In **Menu → User interface**, turn off **Auto-hide controls** or choose a delay from 1 to 60 seconds. To resize the interface, adjust **Interface size** and tap **Apply**. Use **Visible controls** to choose which groups appear when you tap the screen.
- Double-tap the left or right half to go back or forward five seconds.
- Hold the left half to rewind; hold the right half to fast-forward. Release to return to the selected playback speed and previous paused/playing state.

Seeking a paused video keeps it paused. Scrubbing during playback resumes playback at the chosen position. Seeking cannot go before the start or beyond the end.

Holds move the target at 4x forward or 6x backward and decode previews. Release finishes at the release-time target and restores the previous paused/playing state. Preview frequency depends on decoding speed; neither direction queues a backlog of obsolete frames. A seek clears temporal detection state so results from a previous location do not remain on screen.

## December 14 player repair (same 0.4.6 release)

The original hour-long Valea Oltului clip is a fragmented MP4 with zero duration in its initial movie metadata and no `sidx`. Android reported duration zero, which disabled the seek handle. Its extractor also restarted at the first fragment on a seek, making jumps appear frozen while decoding the intervening footage.

RoadView now constructs a read-only virtual segment index and supplies the real duration. It scans metadata, relocates absolute fragment offsets in its read view, and leaves the original video unchanged. There is no re-encoding or full-file cache copy. This fixture needs a 9,032-byte index for 750 segments. Ordinary indexed MP4s retain the platform source path. Unsupported fragmented layouts fall back to the platform extractor; this is not a claim that every possible MP4 layout is seekable.

The seek thumb stays at the chosen target until a decoded frame is delivered. Playback position is updated from decoded frames rather than optimistically reporting a requested position. Holding either side also commits the final target when the finger is released, even if an earlier preview was still decoding.

## Development validation

`PlayerInstrumentation` exercises Android touch dispatch and the decoder on the dedicated Android 33 x86_64 emulator at 1280x720. The repaired build passed 24 checks with the original 2,816,498,583-byte, 1:03:53 clip through a content URI, and 14 checks with the ordinary 20-second MP4. Checks include thumb movement before release, actual rendered-frame timestamps after seeks, repeated backward skips, both holds, paused/playing behavior, near-end jumps and control visibility. Three captured frames were additionally compared with independent OpenCV decoding of the original file; the images matched within one source-frame interval and normal decoder color-conversion differences.

The earlier short-clip test checked reported positions and missed this fragmented-file failure. The extended test checks the image retained after successful Surface rendering. Test activities and their content provider exist only in the debug APK.

`qa/FragmentedMp4IndexTest.java` checks all 750 segment offsets, unchanged media payload, reads crossing the inserted index, duration, EOF, ordinary-file fallback and rejection of a truncated fixture. The original videos remain private test inputs and are not included in the repository or APK.

These are local integration checks, not a physical CC4 or OnePlus performance result. The application still plays video only; it does not add an audio playback path.

## Speed-control validation

The arrows, bounds, seek handle and restoration of the selected rate were exercised through Android touch events. Decoded timestamps verified 0.5x and 2x on a 640x360/30-fps development fixture. The original 1080p/60-fps clip exceeded the software emulator's decoding throughput at 2x; its speed check did not pass. Selecting a rate is not a guarantee that every codec/device can sustain it. Higher rates keep image conversion near 30 frames per wall-clock second instead of multiplying the rendering load. Physical CC4 and OnePlus playback rates remain to be measured.

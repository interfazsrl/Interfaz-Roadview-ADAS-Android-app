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

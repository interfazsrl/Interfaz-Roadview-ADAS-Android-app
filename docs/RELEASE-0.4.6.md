# RoadView 0.4.6

The latest replacement improves far lane alignment and adds trained pothole detection with yellow triangle/orange-glow warnings. [Details and measured limitations](LANES-POTHOLES-20261214.md).

The current replacement also adds up/down playback-speed arrows, per-sign visibility and duration controls, two-second chevron expiry and dashed-divider cancellation, paired lane-tip rendering, red crossing ribbons and filtered vehicle occlusion. [Current corrections and validation limits](ROAD-CORRECTIONS-20261214.md).

The video player now has a larger seek thumb and touch area, an icon-only
play/pause button, and independent player controls. Controls hide after five
seconds or a single video tap; another tap brings them back without hiding the
main RoadView interface. Double-tap left/right skips five seconds. Hold left to
rewind or right to fast-forward, then release to restore the previous playback
state. [Player guide](VIDEO-PLAYER.md).

Sign reminders distinguish painted lane dividers from physical road edges.
End-of-speed events restore a known higher preceding speed only when the history
matches. Radar and end-of-limit reminders have bounded lifetimes. Junction,
crossing, curve and railway passage estimates are kept separate from sign
recognition. [Behavior and limitations](SIGN-STATE.md).

Training candidates and recorded-road regression results are documented
separately. A highlighted frame contains only boxes produced by the detector;
proposal colors and expected annotations are not displayed as detections.
[Training protocol](SIGN-TRAINING.md) · [Evidence protocol](ROAD-SIGN-EVIDENCE.md).

The selected chevron update recognizes 55 of 60 reviewed positive road targets
on the first scan, versus 50 with the original weights; within eight scans the
counts are 59 versus 56. A separate recorded-road regression contains 112 reviewed
distinct sign detections with native highlights. These are curated local tests,
not an overall accuracy or real-time performance claim. Minimum-distance signs,
striped markers, some small signs and side-road applicability remain unresolved.
[Measured results](SIGN-TRAINING-RESULTS-0.4.6.md).

The Windows Lane Lab 1.3 package is unchanged. Its neural lane exports still need
separate evaluation and Android integration. It is not replaced by the sign
training workflow.

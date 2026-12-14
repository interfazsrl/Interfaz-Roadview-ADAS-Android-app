# Sign state and lifetime

The sign row is an experimental visual reminder. It does not determine the legally applicable road rule.

| Observation | Display behavior |
| --- | --- |
| Speed number attached to a detected car, van, bus or truck | Reject it as a posted speed limit. Vehicle context is evaluated before direction/display filtering. |
| End of the current speed limit | Show the end badge for five seconds. Restore the preceding observed speed only when it was higher than the ended limit; otherwise show no speed. A mismatched or absent history never invents a speed. |
| Radar sign | Show for ten seconds from confirmation. Repeated observations of the same tracked panel do not restart this timer. |
| Horizontal chevron panels pointing left or right | Single or repeated arrows are eligible. All triangular bend warnings are excluded. A confirmed opposite direction replaces the old direction. Retire after an observed bend followed by supported straight travel, or after two seconds without a new sighting. |
| Give way / priority | Retire on crossing/intersection passage, or after ten accumulated seconds of measured travel without another sighting. Standing still pauses this timeout. A fresh confirmed sighting restarts it. |
| STOP | Retire on the corresponding passage estimate, with a fallback of ten seconds without a new sighting. |
| Pedestrian crossing / crossing-ahead warning | Retire on passage, with a five-second unseen fallback when passage estimation fails. |
| Railway warning | An advance warning alone does not locate the tracks. An approached immediate crossing marker and subsequent road motion provide a passage estimate. A ten-second unseen timeout is the fallback. Exact rail/barrier geometry is not yet a separately trained detector. |
| Solid left lane divider for more than five consecutive seconds | Add a marking-derived no-overtaking reminder only when another lane across the left divider has geometric support. Two boundaries of the current lane alone are not evidence of two lanes. Physical edges and unknown geometry are excluded. |
| Dashed left divider for two consecutive seconds | Suppress the displayed no-overtaking reminder, including a remembered posted sign. This clearing step does not require an additional detected outer lane. A newly confirmed sign or a qualifying five-second solid interval can re-arm it. Missing geometry is not dashed paint and breaks the interval. This is a requested display policy, not a determination that overtaking is permitted. |

The Signs menu has individual display switches and 1–30 second duration controls for finite reminders. The table shows defaults. Hiding an ending-event icon does not prevent it from clearing a remembered restriction. Speed and no-overtaking reminders keep event-based rather than arbitrary time-based expiry.

The model must first confirm a sign; icon support does not imply reliable recognition of every sign variant. Speed values still require numeric confirmation. A new source or seek clears history. End events apply once to a track, preventing repeated history changes or timer extension. Delayed detections from before a passage are ignored.

Priority-junction warnings and pedestrian-crossing advance warnings have separate class mappings. Correct mapping does not prevent a model from misclassifying the symbol. Likewise, a correctly recognized sign may apply to a side road: full road-assignment and sign-facing estimation are not yet validated. Such examples are excluded from accepted own-road evidence rather than counted as successes.

In video mode, event lifetimes use the clip timeline, so pausing playback also pauses these event timers. Curve and intersection clearance are estimates from visible geometry and motion, not map-based localization. Their physical-device accuracy remains to be measured. Waze speed-limit fallback is not part of this version.

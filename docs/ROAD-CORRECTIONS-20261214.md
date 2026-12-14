# RoadView corrections, December 14

This continues the 0.4.6 build. Local validation does not establish physical-device accuracy.

- The player has up/down speed arrows at the right end of its timeline, 48 dp touch targets, a rate label and saved speed. Temporary holds preserve that choice.
- Solid-to-dashed lane transitions can use a single supported gap. Road-edge identity remains independent of paint style. Fresh evidence of an outer divider can release an incorrectly latched edge identity.
- No-overtaking reminders clear after two seconds of a known dashed left divider. Unknown or absent geometry is not counted as dashed.
- Chevron directions replace one another and expire after two seconds without detection. Crossing reminders have a five-second fallback. The Signs section has individual visibility and duration controls.
- Paired lane tips share a measured far depth and a common perspective width while preserving their near geometry. This is spatial coupling, not delayed low-pass motion.
- Only displayed road-user boxes occlude the lane rendering. Detection and sign context still use the full object set.
- Crossing the calibrated reference over a supported boundary turns its ribbon red and retains the red panel pulse. Lead-vehicle image height gradually colors panels green to red; it is not a calibrated distance measurement.
- Construction-panel rejection requires tall panel geometry and repeated diagonal color bands. Color alone is insufficient to reject a pedestrian.

## Validation and limits

Native state/rendering checks passed for sign expiry and replacement, two-second dashed clearing, hidden end-event handling, filtered occlusion, perspective-invariant panels, common lane tips, progressive proximity colors and both crossing directions. A synthetic solid-to-dashed sequence with one long gap now changes style without losing its track.

Every source frame was replayed through the native lane renderer for 42:35–42:55 (1,200 frames) and 20:02–20:10 (480 frames). The retained renderings still show intermittent loss of the left contour. The style-transition fix does not establish that all real-road dash gaps are solved. No manually drawn line was inserted into those outputs.

On 12 manually isolated construction-panel references from the supplied images, the rejection helper returned true for all 12. It retained 11 visually reviewed pedestrian crops. These small reference tests are not full-frame detector recall or validation of every high-visibility garment.

The sign candidate updates only output row 71 in addition to the already released rows 160/161. The reviewed 61-target regression retains the released result: 59/60 positive targets found within eight still-image scans, one wrong class, and the known negative still incorrectly reported. This is not a new improvement from 56 to 59: 56 was the earlier unadapted base model. In four additional end-of-overtaking events, the released weights found none; the candidate found the sign in three events. The fourth remains missed. Repeated still-image inference is not live-video recall.

The newly trained billboard gate candidates were **not promoted**. A linear candidate failed to reject the printed truck. A small nonlinear candidate rejected that billboard but also rejected 8/67 existing positive holdout crops; no low-confidence truck was present in that holdout, so restricting its use to trucks would not provide adequate validation. The 13:11–13:15 billboard error remains open.

Pothole detection is **not enabled**. Four public candidates were evaluated on the supplied 47:28–49:00 road interval. The sampled tests yielded no verified potholes. A denser 369-frame, two-crop scan of one candidate produced 17 raw outputs, all on worn paint/road seams after visual review. Those boxes are retained as failed experimental output, not relabeled as successes. The requested yellow triangle/orange glow must be driven by a validated detector; no fabricated markers are added.

Private footage, crops, failed candidates and raw reports remain local and are not shipped in the APK or repository. See [video controls](VIDEO-PLAYER.md) and [sign policy](SIGN-STATE.md).

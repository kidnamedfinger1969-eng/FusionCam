# Scene-aware regional image processing milestone

This milestone carries FusionCam's local skin, landscape and fine-texture cues into all three current photo-finishing paths:

- Ordinary JPEG finishing
- Five-frame Night Mode temporal fusion
- Three-frame Fusion HDR exposure fusion

## Ordinary JPEG finishing

The existing block-sampled region classifier identifies conservative skin-like colour regions, coherent foliage/sky-like regions, and multi-directional local texture. The JPEG processor adjusts chroma denoising, luminance denoising, sharpening and saturation by region. Regions that are both skin-like and textured receive an intermediate treatment so small facial details are not handled like flat skin.

## Night Mode

The reference frame remains the anchor. The processor samples native-resolution 3x3 neighbourhoods at the centre of each 16x16 block and reuses that region cue across the block. Additional accepted burst frames are weighted as follows:

| Region | Additional-frame temporal contribution |
| --- | ---: |
| Ordinary | 100% |
| Skin | 82% |
| Fine texture | 76% |
| Landscape | 92% |
| Skin + fine texture | 68% |

These are multipliers on the existing confidence score, not output-strength or image-quality percentages. Existing exposure consistency, alignment, local-motion, chroma and edge-pattern checks remain in place.

## Fusion HDR

The centre exposure is similarly classified from native-resolution neighbourhoods, sampled once per 16x16 block. In safe, well-exposed midtones, alternate exposures are gently downweighted in skin and fine-detail regions to keep more centre-frame local structure.

The regional restraint is disabled when the centre pixel is outside the safe midtone range, the centre exposure's well-exposed weight is too low, or a colour channel is clipped. In those cases the existing alternate-exposure weights remain unchanged, protecting highlight and shadow recovery.

## Validation status

Automated verification passed in GitHub Actions:

- Build #894: ordinary JPEG skin/texture profile and regression test.
- Build #895: Night Mode region-aware temporal weighting and regression tests.
- Build #897: Fusion HDR region-aware weighting, clipped-highlight recovery regression, unit tests, and debug APK compilation.

The APK from Build #897 was approximately 7.05 MB. Its SHA-256 was:

`0f137d7e2be9db250aea8ffb3ad5498eca2a43420c21d2d5d3c723ba638e690a`

## Limitations and device QA still required

These region cues are lightweight deterministic colour and local-contrast heuristics, not a trained semantic AI model. They can confuse skin with similarly coloured objects, sky with other blue surfaces, or fine texture with noise. The 16x16 profile sampling is intended to bound the added CPU and memory work, but sustained performance and thermal behaviour still need measurement on the Galaxy A54.

Successful unit tests and APK compilation do not prove photographic improvement. The output still needs real-device comparisons for natural skin texture, foliage and sky gradients, fine repeated detail, moving subjects, clipped highlights, low-light noise and processing time. No artificial detail reconstruction or neural scene segmentation is claimed by this milestone.

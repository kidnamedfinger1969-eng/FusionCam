# Scene-aware photo processing (current development branch)

FusionCam now has a deterministic, on-device regional cue classifier for three visual properties:

- **Skin-like colour regions:** conservative YCbCr colour bounds plus agreement from nearby pixels.
- **Landscape-like regions:** coherent foliage-green or blue-sky neighbourhoods.
- **Fine texture:** multi-directional local contrast with a coherence check to reduce false positives from random grain.

These are lightweight image cues, not a trained semantic segmentation model. They can confuse skin with similarly coloured materials and sky with other blue surfaces. Unknown pixels remain general-purpose regions.

## Where the cues are applied

- **Ordinary JPEG finishing:** a representative native-resolution 3×3 neighbourhood is sampled for each 16×16 block. The regional profile moderates chroma/luminance denoising, sharpening and saturation. Skin-plus-texture receives a middle treatment so fine facial detail is not treated like flat skin.
- **Three-frame Fusion HDR:** the centre exposure is classified once per 16×16 block. In safe, already well-exposed midtones, alternate-exposure contributions are gently reduced for skin and fine texture to retain more local structure. Deep shadows, clipped highlights, and clipped colour channels bypass the regional restraint so the alternate exposures remain available for dynamic-range recovery.

## Performance and validation

The classifier uses primitive arithmetic and returns a bit mask; it allocates no objects in the full-resolution pixel loop. Region labels are sampled once per block rather than for every pixel. JPEG processing remains row-streamed, and HDR processing keeps the existing tiled decoder design.

Unit tests cover several skin-tone ranges, coherent foliage and sky cues, flat regions, repeated texture, random-noise rejection, regional weighting, and the rule that highlight/shadow recovery is not reduced. Passing unit tests and compiling an APK do not establish improved image quality or sustained performance on the Galaxy A54; those still require real-device before/after captures and thermal/timing measurements.

**Night Mode engine integration is now present on this branch:** the five-frame processor samples the reference frame's native-resolution region cues per 16×16 block and uses them to moderate temporal contributions. The engine checks exposure consistency, rejects ambiguous global alignment, estimates local motion confidence, and falls back to the unmodified centre frame when the burst is unsafe. The Night Mode capture sequence and its UI selection are not yet connected in MainActivity, so this engine is not yet reachable as a user-facing mode.
# Scene-aware photo processing (current development branch)

FusionCam now has a deterministic, on-device regional cue classifier for three visual properties:

- **Skin-like colour regions:** conservative YCbCr colour bounds plus agreement from nearby pixels.
- **Landscape-like regions:** coherent foliage-green or blue-sky neighbourhoods.
- **Fine texture:** multi-directional local contrast with a coherence check to reduce false positives from random grain.

Each 16×16 block is sampled on a 3×3 spatial lattice. Skin, landscape and texture cues are combined with independent majority votes, so one atypical sample cannot label the whole block; skin and texture can still coexist when both have broad support. Before colour-specific treatment is applied, the output pixel gets a final inexpensive skin/foliage/sky colour check. This prevents a mixed block's majority vote from making a background pixel inherit skin or landscape treatment. The fine-texture label remains block-based so individual smooth pixels inside hair, fabric, foliage and other repeated detail do not lose protection.

These are lightweight image cues, not a trained semantic segmentation model. They can confuse skin with similarly coloured materials and sky with other blue surfaces. Unknown pixels remain general-purpose regions.

## Where the cues are applied

- **Ordinary JPEG finishing:** a representative native-resolution 3×3 neighbourhood is sampled for each 16×16 block. The regional profile moderates chroma/luminance denoising, sharpening and saturation. Both chroma and luminance averaging now require nearby luminance and nearby red/blue chroma residuals, preventing similarly bright but differently coloured surfaces from contributing across an edge. Skin-plus-texture receives a middle treatment so fine facial detail is not treated like flat skin.
- **Three-frame Fusion HDR:** the centre exposure is classified once per 16×16 block. In safe, already well-exposed midtones, alternate-exposure contributions are gently reduced for skin and fine texture to retain more local structure. Deep shadows, clipped highlights, and clipped colour channels bypass the regional restraint so the alternate exposures remain available for dynamic-range recovery.

Flash-fired ordinary JPEGs also receive a restrained skin-highlight soft knee, but only when EXIF confirms that the flash fired and both the regional cue and pixel colour identify skin-like content. This is a finishing adjustment, not clipped-highlight recovery; non-flash or unknown-flash images stay on the normal path.

## Performance and validation

The classifier uses primitive arithmetic and returns a bit mask; it allocates no objects in the full-resolution pixel loop. Region labels are sampled once per block rather than for every pixel. JPEG processing remains row-streamed, and HDR processing keeps the existing tiled decoder design.

Unit tests cover several skin-tone ranges, coherent foliage and sky cues, flat regions, repeated texture, random-noise rejection, regional weighting, and the rule that highlight/shadow recovery is not reduced. Passing unit tests and compiling an APK do not establish improved image quality or sustained performance on the Galaxy A54; those still require real-device before/after captures and thermal/timing measurements.

**Night Mode is now connected to the Advanced Photo menu on this branch:** the shutter captures five same-exposure JPEGs, saves the centre frame first as the recovery original, and attempts fusion only after camera-lock cleanup and capture completion. The five-frame processor checks EXIF exposure consistency, rejects ambiguous global alignment, estimates local-motion confidence, and falls back to the centre photo when a burst is unsafe. Its local spatial-confidence check also compares fractional-coordinate colour-edge structure, not luminance alone, to reduce same-brightness chroma ghosting. Sub-pixel-aligned edge-confidence neighbourhoods are sampled at the same fractional coordinates as each fused centre pixel. Both standard video and the separate constrained-high-speed recorder now measure encoded cadence using monotonic presentation timestamps, including valid negative timestamp origins. Regional skin/landscape/texture labels are sampled from the native-resolution reference JPEG into a correctly aligned two-dimensional 16×16 grid. A separate motion gate rejects a burst only when the preview-analysis score is finite, fresh (no older than 1.2 seconds), and above the configured threshold. Flash is blocked and AI exposure/face-metering writes are paused during the burst. AE/AWB locks are requested only when the camera advertises them; unsupported locks rely on strict EXIF consistency checks. Physical Galaxy A54 validation is still required.
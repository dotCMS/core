# libvips Image Engine (vips-ffm)

A feature-flagged, drop-in alternative to the legacy pure-JVM image filters
(`com.dotmarketing.image.filter`), backed by [libvips](https://www.libvips.org/)
through the [vips-ffm](https://github.com/lopcode/vips-ffm) Panama FFM bindings.

The legacy engine is untouched and is still selectable, but it is **not** the default:
`IMAGE_API_USE_LIBVIPS` defaults to `true`, so the libvips engine is used whenever the
native library is loadable - which it is in the shipped images - and the legacy engine
is the fallback. This engine is selected **per request** and falls back automatically
when libvips can't do the job.

## Enabling

| Property | Default | Effect |
|----------|---------|--------|
| `IMAGE_API_USE_LIBVIPS` | `true` | Use the libvips engine for the image exporter chain. Set to `false` to force the legacy Java2D engine. Even when `true`, the engine only activates if the native libvips library is present. |
| `IMAGE_API_LIBVIPS_FALLBACK` | `true` | If a libvips op fails (corrupt image, missing delegate), run the legacy filter instead of erroring. |

### Resize, thumbnail, and generation limits (both engines)

| Property | Default | Environment override |
|----------|---------|----------------------|
| `image.resize.max.width` | 5,000 px | `DOT_IMAGE_RESIZE_MAX_WIDTH` |
| `image.resize.max.height` | 5,000 px | `DOT_IMAGE_RESIZE_MAX_HEIGHT` |
| `image.resize.max.pixels` | 16,000,000 pixels per frame | `DOT_IMAGE_RESIZE_MAX_PIXELS` |
| `IMAGE_GENERATION_SIMULTANEOUS_REQUESTS` | 10 generations per instance | `DOT_IMAGE_GENERATION_SIMULTANEOUS_REQUESTS` |

Resize, scale, and thumbnail fit oversized outputs proportionally. For thumbnails the
limit applies to the padded canvas. `IMAGE_MAX_PIXEL_SIZE` (5,000 px by default) remains
an additional ceiling on both axes. Requests for the same effective size and otherwise
identical transform settings share a rendition. Older renditions may be regenerated once
after upgrading.

The generation limit is shared across exporters and is read at startup. At capacity,
new generations return `503` without queueing; cache hits and original downloads are
unaffected. In shared-completed storage, a chain that resizes an earlier transform
may need to regenerate that intermediate on a cold node before it can locate its rendition.

### Operation-cache tuning (optional)

libvips keeps a global cache of operation *results*. dotCMS already caches finished
renditions on disk (`dotGenerated`) and serves mostly unique transforms, so the
in-process cache rarely hits and mainly pins memory — therefore it is **disabled by
default**. Re-enable it (and tune it) with these, applied once at engine init. This is
**not** a per-operation memory cap; a single op's buffers are bounded by the image and
freed when its arena closes.

| Property | Default | Effect |
|----------|---------|--------|
| `IMAGE_LIBVIPS_CACHE_DISABLED` | `true` | Operation cache off (lowest, most predictable memory). Set `false` to re-enable libvips' default cache. |
| `IMAGE_LIBVIPS_CACHE_MAX_MEM` | libvips default (~100 MB) | Max cache memory in **bytes** (e.g. `268435456` = 256 MB). Only applies when not disabled. |
| `IMAGE_LIBVIPS_CACHE_MAX` | libvips default | Max number of cached operations. |
| `IMAGE_LIBVIPS_CACHE_MAX_FILES` | libvips default | Max cached open files. |

> Remember the `DOT_` env prefix: `DOT_IMAGE_LIBVIPS_CACHE_DISABLED=false`,
> `DOT_IMAGE_LIBVIPS_CACHE_MAX_MEM=268435456`, etc.

The engine only activates when the flag is on **and** native libvips is loadable
(`VipsManager.isEnabled()`); otherwise the legacy engine is used transparently.

> **Setting the flag via environment variable:** dotCMS `Config` only reads env
> overrides with the `DOT_` prefix (and `.`/`-` become `_`). So to *change* the flag the
> variable is **`DOT_IMAGE_API_USE_LIBVIPS`**, not `IMAGE_API_USE_LIBVIPS`. An unprefixed
> variable is silently ignored, which means the flag keeps its default (`true`) - **not**
> that the engine drops back to legacy. Use `DOT_IMAGE_API_USE_LIBVIPS=false` to force the
> legacy engine. The fallback override is `DOT_IMAGE_API_LIBVIPS_FALLBACK`.

## Native dependency

Unlike the legacy stack (pure-JVM: TwelveMonkeys, PDFBox, Batik, webp-imageio),
this engine needs native libraries on the host:

- **Linux/production and CI**: libvips is built from source into `/usr/local/libvips`
  by `docker/java-base/build-libvips.sh` with the **ImageMagick and OpenEXR delegates
  disabled**, then copied into the runtime and dev-env images. Builds are published as
  `dotcms/java-base:<java-version>`; CI extracts that prefix so the parity tests exercise
  exactly what ships. Do **not** install Ubuntu's `libvips42`: on noble it hard-depends
  on `libmagickcore-6.q16-7t64` and `libopenexr-3-1-30`, which carry unpatched CVEs and
  have no fixed version in the archive. `docker/java-base/verify-libvips.sh` is the
  acceptance gate any such build must pass; no extra JVM args are needed beyond
  `--enable-native-access=ALL-UNNAMED`.
- **macOS (local dev)**: `brew install vips`. SIP strips `DYLD_*` from forked
  JVMs, so point the loader straight at the dylibs:
  ```
  -Dvipsffm.libpath.args="-Dvipsffm.libpath.vips.override=/opt/homebrew/lib/libvips.42.dylib \
    -Dvipsffm.libpath.glib.override=/opt/homebrew/lib/libglib-2.0.0.dylib \
    -Dvipsffm.libpath.gobject.override=/opt/homebrew/lib/libgobject-2.0.0.dylib"
  ```

Format coverage (PDF, SVG, AVIF/HEIC, animated GIF) depends on the **delegates
compiled into the host libvips** — poppler/pdfium, librsvg, libheif, cgif. Verify
the target container's build; `IMAGE_API_LIBVIPS_FALLBACK` covers any gap at runtime.

### Format coverage in the shipped images

The shipped images deliberately exclude the ImageMagick and OpenEXR delegates, because
the Ubuntu packages they drag in (`libmagickcore-6.q16-7t64`, `libopenexr-3-1-30`) carry
unpatched CVEs with no fixed version in noble. That removes everything only those two
delegates provided:

| Result | Formats |
|--------|---------|
| **Native libvips** (unchanged) | AVIF/HEIC encode+decode, WebP, JXL, JPEG2000, TIFF, PNG (spng), JPEG, animated GIF, PDF (poppler), SVG (librsvg), PNM, FITS, Matlab, OpenSlide |
| **Legacy JVM fallback** (slower, different decoder semantics) | PSD, BMP, PCX, TGA, PICT, SGI, IFF, ICNS, HDR |
| **No longer supported** | ICO, DDS, DPX, XCF, and EXR (in any form) |

`IMAGE_API_LIBVIPS_FALLBACK=true` handles the middle row automatically, but it cannot
recover the last row - those formats have no JVM decoder either, so they fail the same
way they would under the legacy engine alone. `EPS`/`PS` were already unusable (they
need Ghostscript, which the images do not install) and are unchanged by this.

> **AVIF encode** needs libheif built with an AV1 encoder. On Ubuntu that's the
> `libheif-plugin-aomenc` package — a *Recommends* that `--no-install-recommends`
> drops, so it must be listed explicitly (it is, in the runtime Dockerfile). Without
> it, `heifsave` reports "Unsupported compression". AVIF/HEIC *decode* works with
> stock `libheif1`.

Requires **JDK 23+** (FFM); dotCMS runs on Java 25.

## Parameter contract

Static libvips Resize/Scale inputs are normalised to their displayed EXIF orientation before
applying size constraints. A 2016×1512 JPEG with orientation 6 is displayed as 1512×2016, so
`resize_w/500` produces 500×666 rather than stretching it into 500×375. Supplying both width
and height still forces those exact dimensions. The dimension-query API continues returning
stored header dimensions, matching the legacy contract.

Parameter names and URL syntax match the legacy engine. Every filter subclasses the legacy
`ImageFilter`, reusing its cache-file naming, `overwrite()` short-circuit and prefix parsing, so
URLs like `…/filter=resize,jpeg/resize_w/800/jpeg_q/70` work unchanged. Pixel output differs
(libvips lanczos3 vs jhlabs/TwelveMonkeys). EXIF-oriented Resize/Scale geometry also differs:
with `DOT_IMAGE_API_USE_LIBVIPS=false`, or when `IMAGE_API_LIBVIPS_FALLBACK` invokes the legacy
filter, sizing uses stored dimensions without normalising orientation (500×375 in the example
above). Cached renditions are not automatically invalidated by this fix; clear affected generated
renditions and CDN entries before retesting, leaving original assets untouched.

## Filter coverage

| Filter | Class | libvips op |
|--------|-------|-----------|
| crop | `VipsCropImageFilter` | `extract_area` (+ ported focal-point math) |
| resize / scale | `VipsResizeImageFilter` / `VipsScaleImageFilter` | `thumbnail` (shared `ResizeCalc`) |
| subsample | `VipsSubSampleImageFilter` | streaming `thumbnail` |
| thumbnail | `VipsThumbnailImageFilter` | `thumbnail` + `flatten` + `gravity` |
| rotate | `VipsRotateImageFilter` | `rotate` |
| flip | `VipsFlipImageFilter` | `flip` |
| gamma | `VipsGammaImageFilter` | `gamma` |
| grayscale | `VipsGrayscaleImageFilter` | `colourspace(B_W)` |
| hsb | `VipsHsbImageFilter` | `sRGB2HSV` + `linear` + `HSV2sRGB` (approx) |
| exposure | `VipsExposureImageFilter` | `linear` gain (approx) |
| jpeg | `VipsJpegImageFilter` | `jpegsave` (Q + interlace) |
| png | `VipsPngImageFilter` | `pngsave` |
| webp | `VipsWebPImageFilter` | `webpsave` (Q + lossless) |
| gif | `VipsGifImageFilter` | `gifsave` (animated, `n=-1`) |
| pdf | `VipsPdfImageFilter` | `pdfload` (page + dpi) |
| **smartcrop** | `VipsSmartCropImageFilter` | `smartcrop` — **new, no legacy equivalent** |
| **avif** | `VipsAvifImageFilter` | `heifsave` (AV1) — **new, no legacy equivalent** |

## New libvips-only filters — usage

These two have **no legacy equivalent**, so they only work when the engine is enabled
(`DOT_IMAGE_API_USE_LIBVIPS=true`); on the legacy engine the filter key is unknown and
silently dropped.

### smartcrop — content-aware crop

Crops to an exact box centred on the most salient region (not the geometric centre).

| Param | Type | Default | Meaning |
|-------|------|---------|---------|
| `smartcrop_w` | int | source width | Target width (clamped to source) |
| `smartcrop_h` | int | source height | Target height (clamped to source) |
| `smartcrop_mode` | enum | `attention` | `attention` (saliency) \| `entropy` (busiest region) \| `centre` |

```
# explicit filter syntax
/contentAsset/image/<id>/asset/filter/smartcrop/smartcrop_w/400/smartcrop_h/400/smartcrop_mode/attention

# ShortyServlet shorthand: crop tokens + /smart
/dA/<id>/400cw/400ch/smart
```

Requesting a box larger than the source returns the largest valid crop (no error).

### avif — AVIF (AV1) output

| Param | Type | Default | Meaning |
|-------|------|---------|---------|
| `avif_q` | int (0-100) | 50 | Quality |
| `avif_lossless` | present | off | Lossless encode |
| `avif_effort` | int (0-9) | 4 | Encoder effort/speed tradeoff |

```
# explicit filter syntax
/contentAsset/image/<id>/asset/filter/avif/avif_q/50

# ShortyServlet shorthand (mirrors /webp, /jpeg); honours an explicit /(\d+)q
/dA/<id>/1024w/avif
/dA/<id>/1024w/50q/avif

# chain: resize then AVIF
/contentAsset/image/<id>/asset/filter/resize,avif/resize_w/1024/avif_q/50
```

> AVIF `Q` is **not** comparable to WebP/JPEG `Q` — at low Q it is much smaller than WebP,
> at high Q it can be larger. Around Q≈40–50 it is a clear win. Requires the libheif AV1
> encoder (`libheif-plugin-aomenc`) in the host libvips build.

## Architecture

- `VipsManager` — native init/availability probe (memoized), `Vips.run` arena
  wrapper, null-safe metadata reads. All work for one filter runs inside a single
  arena so no native `VImage` escapes its lifetime.
- `VipsImageFilter` — base class: legacy cache machinery + `transform(in,out,params)`
  pixel hook + per-op legacy fallback.
- `VipsImageFilterApiImpl` — implements `ImageFilterAPI`; `resolveFilters` returns
  the libvips filter classes for the same canonical keys.
- `ImageFilterExporter` — the dispatch seam; picks the engine via the flag.

See `NEW-FEATURES.md` for capabilities this engine unlocks beyond parity.

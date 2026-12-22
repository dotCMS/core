package com.dotmarketing.image.vips;

import app.photofox.vipsffm.VImage;
import app.photofox.vipsffm.VipsOption;
import app.photofox.vipsffm.enums.VipsCompassDirection;
import app.photofox.vipsffm.enums.VipsExtend;
import com.dotmarketing.image.filter.ResizeCalc;
import java.io.File;
import java.util.List;
import java.util.Map;

/**
 * libvips equivalent of {@link com.dotmarketing.image.filter.ThumbnailImageFilter}: fit the image
 * inside a {@code w x h} box maintaining aspect ratio, then centre it on a solid background-coloured
 * canvas fitted to the output budget.
 */
public class VipsThumbnailImageFilter extends VipsImageFilter {

    @Override
    public String[] getAcceptedParameters() {
        return new String[] {
                "w (int) specifies width",
                "h (int) specifies height",
                "bg (int) must be 9 digits of rgb (000000000=black, 255255255=white) for background color"
        };
    }

    /** Uses the same bounded canvas size for cache lookup and generation. */
    @Override
    public File prepare(final File file, final File metadataSource, final Map<String, String[]> parameters) {
        return getResultsFile(file, bounded(metadataSource, parameters));
    }

    /** Protects direct callers from using a rendition made before the limit. */
    @Override
    public File runFilter(final File file, final Map<String, String[]> parameters) {
        return super.runFilter(file, bounded(file, parameters));
    }

    /** Renders to the bounded canvas, including when called outside the exporter. */
    @Override
    protected void transform(final File in, final File out, final Map<String, String[]> parameters) {
        final Map<String, String[]> bounded = bounded(in, parameters);
        final int boxW = intParam(bounded, "w", 0);
        final int boxH = intParam(bounded, "h", 0);
        final String[] bgParam = parameters.get(getPrefix() + "bg");
        // bg must be exactly 9 digits (rrrgggbbb); fall back to white on bad input.
        final String rgb = (bgParam != null && bgParam[0] != null && bgParam[0].matches("\\d{9}"))
                ? bgParam[0] : "255255255";
        final double r = Integer.parseInt(rgb.substring(0, 3));
        final double g = Integer.parseInt(rgb.substring(3, 6));
        final double b = Integer.parseInt(rgb.substring(6));

        VipsManager.run(arena -> {
            // Fit within the box, maintaining aspect ratio (no FORCE).
            VImage thumb = VImage.thumbnail(arena, in.getAbsolutePath(), boxW,
                    VipsOption.Int("height", boxH), VipsManager.FAIL_ON_TRUNCATED);
            // Drop any alpha onto the requested background so the canvas colour shows through.
            if (thumb.hasAlpha()) {
                thumb = thumb.flatten(VipsOption.ArrayDouble("background", List.of(r, g, b)));
            }
            // Centre on an exact boxW x boxH canvas, padding with the background colour.
            final VImage canvas = thumb.gravity(VipsCompassDirection.COMPASS_DIRECTION_CENTRE, boxW, boxH,
                    VipsOption.Enum("extend", VipsExtend.EXTEND_BACKGROUND),
                    VipsOption.ArrayDouble("background", List.of(r, g, b)));
            canvas.writeToFile(out.getAbsolutePath());
        });
    }

    /** Reads source dimensions only when the request supplies one side. */
    private Map<String, String[]> bounded(final File source, final Map<String, String[]> parameters) {
        return ResizeCalc.thumbnailParams(getPrefix(), parameters,
                () -> new VipsImageFilterApiImpl().getWidthHeight(source));
    }
}

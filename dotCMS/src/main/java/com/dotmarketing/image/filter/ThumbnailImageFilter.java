package com.dotmarketing.image.filter;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.Map;
import javax.imageio.ImageIO;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.util.Config;

public class ThumbnailImageFilter extends ImageFilter {
    public String[] getAcceptedParameters() {
        return new String[] {"w (int) specifies width", "h (int) specifies height",
                "bg (int) must be 9 digits of rgb (000000000=black, 255255255=white) for background color"

        };
    }

    public static final int DEFAULT_HEIGHT = Config.getIntProperty("DEFAULT_HEIGHT", 100);
    public static final int DEFAULT_WIDTH = Config.getIntProperty("DEFAULT_WIDTH", 100);
    public static final Color DEFAULT_BG_COLOR = new Color(Config.getIntProperty("DEFAULT_BG_R_COLOR"),
                    Config.getIntProperty("DEFAULT_BG_G_COLOR"), Config.getIntProperty("DEFAULT_BG_B_COLOR"));

    /** Uses the bounded canvas size for rendition lookup, including chained thumbnails. */
    @Override
    public File prepare(final File file, final File metadataSource, final Map<String, String[]> parameters) {
        return getResultsFile(file, bounded(metadataSource, parameters));
    }

    /** Renders the source centred in a canvas that fits the output budget. */
    @Override
    public File runFilter(final File file, final Map<String, String[]> parameters) {
        final Map<String, String[]> bounded = bounded(file, parameters);
        final File result = getResultsFile(file, bounded);
        if (!overwrite(result, bounded)) {
            return result;
        }

        final int width = Integer.parseInt(bounded.get(getPrefix() + "w")[0]);
        final int height = Integer.parseInt(bounded.get(getPrefix() + "h")[0]);
        final String rgb = parameters.getOrDefault(getPrefix() + "bg", new String[]{"255255255"})[0];
        final Color color = new Color(Integer.parseInt(rgb.substring(0, 3)), Integer.parseInt(rgb.substring(3, 6)),
                Integer.parseInt(rgb.substring(6)));

        final File staged = stagingFileFor(result);
        try {
            final ImageFilterAPI images = ImageFilterAPI.apiInstance.get();
            final Dimension source = images.getWidthHeight(file);
            final double scale = Math.min((double) width / source.width, (double) height / source.height);
            final int thumbWidth = Math.clamp((int) Math.ceil(scale * source.width), 1, width);
            final int thumbHeight = Math.clamp((int) Math.ceil(scale * source.height), 1, height);
            final BufferedImage thumbnail = images.intelligentResize(file, thumbWidth, thumbHeight);
            final BufferedImage canvas = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            final Graphics2D graphics = canvas.createGraphics();
            try {
                graphics.setColor(color);
                graphics.fillRect(0, 0, width, height);
                graphics.drawImage(thumbnail, (width - thumbnail.getWidth()) / 2,
                        (height - thumbnail.getHeight()) / 2, null);
            } finally {
                graphics.dispose();
                thumbnail.flush();
            }

            try {
                if (!ImageIO.write(canvas, FILE_EXT, staged)) {
                    throw new IOException("unable to encode thumbnail");
                }
            } finally {
                canvas.flush();
            }
            publishRendition(staged, result);
            return result;
        } catch (Exception e) {
            throw new DotRuntimeException("unable to convert file: " + file, e);
        } finally {
            staged.delete();
        }
    }

    /** Normalizes cache and render parameters without decoding pixels. */
    private Map<String, String[]> bounded(final File source, final Map<String, String[]> parameters) {
        return ResizeCalc.thumbnailParams(getPrefix(), parameters,
                () -> ImageFilterAPI.apiInstance.get().getWidthHeight(source));
    }

}

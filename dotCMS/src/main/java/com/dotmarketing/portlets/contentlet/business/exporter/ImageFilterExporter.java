package com.dotmarketing.portlets.contentlet.business.exporter;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import com.dotmarketing.exception.DotRuntimeException;
import com.dotmarketing.image.ImageEngine;
import com.dotmarketing.image.filter.ImageFilter;
import com.dotmarketing.image.filter.ImageFilterAPI;
import com.dotmarketing.image.filter.PDFImageFilter;
import com.dotmarketing.image.filter.StrictImageReader;
import com.dotmarketing.image.gif.GifDecoder;
import com.dotmarketing.image.vips.VipsManager;
import com.dotmarketing.util.WebKeys;
import com.dotmarketing.portlets.contentlet.business.BinaryContentExporter;
import com.dotmarketing.portlets.contentlet.business.BinaryContentExporterException;
import com.dotmarketing.util.Config;
import com.dotmarketing.util.ConfigUtils;
import com.dotmarketing.util.Logger;
import com.dotmarketing.util.UtilMethods;
import io.vavr.control.Try;

/**
 * 
 * An exporter that can take 1 or more filters in a chain
 * <p>
 * the chain is provided by the "filter=" parameter You can chain filters so that you resize then
 * crop to produce the resulting image
 * <p>
 * 
 */

public class ImageFilterExporter implements BinaryContentExporter {
    
    private static final int DEFAULT_GENERATION_LIMIT = 10;
    // Exporters can be created per request, so generation and recovery share a per-instance limit.
    private static final Semaphore semaphore = new Semaphore(Math.max(1,
            Try.of(() -> Config.getIntProperty("IMAGE_GENERATION_SIMULTANEOUS_REQUESTS", DEFAULT_GENERATION_LIMIT))
                    .getOrElse(DEFAULT_GENERATION_LIMIT)));
    private static final long MIN_VALID_FILE_LENGTH = 50L;

    /** Resolve the active engine without changing the URL parameter contract. */
    ImageFilterAPI imageFilterAPI() {
        return ImageEngine.resolve();
    }

    /** Serve a cached rendition or reserve capacity for the entire filter chain. */
    @Override
    public BinaryContentExporterData exportContent(File file, final Map<String, String[]> input)
            throws BinaryContentExporterException {
        final String extension = UtilMethods.getFileExtension(file.getName());
        if (UtilMethods.isVectorImage(extension)) {
            Logger.debug(getClass(), () -> "Skipping vector image transformation for " + extension);
            return new BinaryContentExporterData(file);
        }

        try {
            final Map<String, String[]> parameters = new LinkedHashMap<>(input);
            final Map<String, Class<? extends ImageFilter>> resolved = imageFilterAPI().resolveFilters(parameters);
            if (resolved.isEmpty()) {
                return new BinaryContentExporterData(file);
            }
            final List<ImageFilter> filters = new ArrayList<>();
            if ("pdf".equalsIgnoreCase(extension) && !resolved.containsKey("pdf")) {
                filters.add(new PDFImageFilter());
            }
            for (final Class<? extends ImageFilter> type : resolved.values()) {
                filters.add(type.getDeclaredConstructor().newInstance());
            }
            parameters.put("filter", resolved.keySet().toArray(String[]::new));
            parameters.put("filters", parameters.get("filter"));
            final boolean shared = ConfigUtils.isDotGeneratedSharedCompleted();
            final File cached = cachedResult(filters, file, new LinkedHashMap<>(parameters), shared);
            if (cached != null) {
                return new BinaryContentExporterData(cached);
            }
            if (!semaphore.tryAcquire()) {
                throw new ImageGenerationBusyException();
            }

            try {
                for (final ImageFilter filter : filters) {
                    final File output = filter.prepare(file, file, parameters);
                    if (output == null) {
                        throw new DotRuntimeException("Missing input for " + filter.getClass().getSimpleName());
                    }
                    if (!output.equals(file)) {
                        file = filter.runFilter(file, parameters);
                    }
                }
                if (shared) {
                    publishToShared(file);
                }
                return new BinaryContentExporterData(file);
            } catch (RuntimeException e) {
                recoverIntermediate(file);
                throw e;
            } finally {
                semaphore.release();
            }
        } catch (ImageGenerationBusyException e) {
            throw e;
        } catch (Exception e) {
            Logger.warnAndDebug(getClass(), e);
            throw new BinaryContentExporterException(e.getMessage(), e);
        }
    }

    /** Check the failed step's input under the generation permit, without masking the failure. */
    private static void recoverIntermediate(final File input) {
        try {
            discardBrokenIntermediate(input);
        } catch (RuntimeException e) {
            Logger.warnAndDebug(ImageFilterExporter.class,
                    "Damaged-intermediate check failed for " + input + ": " + e.getMessage(), e);
        }
    }

    /** Raster formats the pure-JVM decoders can verify when libvips is off; others are never discarded. */
    private static final Set<String> JVM_VERIFIABLE_EXTENSIONS = Set.of("png", "jpg", "jpeg", "gif", "webp");

    /**
     * When a step fails, {@code input} is the file that step was reading. If that file is a cached
     * dotGenerated intermediate that no longer decodes (e.g. a short or damaged write), delete it so the
     * next request regenerates it; otherwise every request reusing it keeps failing.
     *
     * @param input the file the failed step was reading
     */
    static void discardBrokenIntermediate(final File input) {
        discardBrokenIntermediate(input, new File(ConfigUtils.getDotGeneratedPath()));
    }

    /**
     * Same as {@link #discardBrokenIntermediate(File)}, with the cache folder given explicitly.
     *
     * <p>Only a {@code dotGenerated_*} file inside {@code cacheRoot} is ever deleted, so an asset's own
     * binary (or an upload that happens to be named {@code dotGenerated_*}) is never touched. With
     * libvips the check runs natively and covers every format it reads (WebP, AVIF...); without it,
     * the JVM decoders check PNG, JPEG and WebP, and a GIF (by its signature, whatever its extension)
     * must decode every frame, as the legacy GIF resize requires.</p>
     *
     * <p>The file is deleted only if it is still the one that was checked: a request that republished a
     * healthy rendition under the same name in the meantime replaced the file, and that one is kept.</p>
     *
     * @param input the file the failed step was reading
     * @param cacheRoot the local rendition cache the intermediate must live in
     */
    // package-visible for tests
    static void discardBrokenIntermediate(final File input, final File cacheRoot) {
        if (input == null || !input.isFile() || !input.getName().startsWith(WebKeys.GENERATED_FILE)
                || !isInside(input, cacheRoot)) {
            return;
        }
        final boolean vips = VipsManager.isEnabled();
        if (!vips && !JVM_VERIFIABLE_EXTENSIONS.contains(UtilMethods.getFileExtension(input.getName()).toLowerCase())) {
            return;
        }
        final Optional<String> checked = identityOf(input);
        // with libvips the intermediate was written by this engine, so failing to decode it means it is damaged
        final boolean damaged = vips ? !VipsManager.decodesFully(input) : !decodesOnJvm(input);
        if (damaged && checked.isPresent() && checked.equals(identityOf(input)) && input.delete()) {
            Logger.warn(ImageFilterExporter.class,
                    "Discarded a damaged image intermediate so it is regenerated: " + input);
        }
    }

    /**
     * Tells whether the JVM decoders read a file fully: its first image without a truncation warning
     * and, for a GIF, every frame with the same {@link GifDecoder} check as the legacy GIF resize. A
     * decoder exception (a frame without a color table, for example) counts as not decoding.
     *
     * @param file the intermediate
     * @return true when the file decodes
     */
    private static boolean decodesOnJvm(final File file) {
        return Try.run(() -> StrictImageReader.read(file)).isSuccess()
                && (!isGif(file) || Try.of(() -> new GifDecoder().read(file.getAbsolutePath()) == GifDecoder.STATUS_OK)
                        .getOrElse(false));
    }

    /**
     * Identifies the file currently at a path by its file key (device and inode where the filesystem
     * has one), modification time and size, so a replacement published under the same name is told
     * apart from the file that was checked.
     *
     * @param file a file
     * @return its identity, or empty when it cannot be read
     */
    private static Optional<String> identityOf(final File file) {
        return Try.of(() -> {
            final java.nio.file.attribute.BasicFileAttributes attributes =
                    Files.readAttributes(file.toPath(), java.nio.file.attribute.BasicFileAttributes.class);
            return attributes.fileKey() + "|" + attributes.lastModifiedTime().toMillis() + "|" + attributes.size();
        }).toJavaOptional();
    }

    /**
     * Tells whether a file starts with the GIF signature. The legacy resize can write animated GIF bytes
     * to a rendition named {@code .png}, so the extension is not enough.
     *
     * @param file a file
     * @return true when the file starts with {@code GIF8}
     */
    private static boolean isGif(final File file) {
        return Try.of(() -> {
            try (java.io.InputStream in = Files.newInputStream(file.toPath())) {
                final byte[] head = in.readNBytes(4);
                return head.length == 4 && head[0] == 'G' && head[1] == 'I' && head[2] == 'F' && head[3] == '8';
            }
        }).getOrElse(false);
    }

    /**
     * Tells whether a file lives under a folder, comparing real paths so {@code ..} or a symlink cannot
     * escape it.
     *
     * @param file a file
     * @param root a folder
     * @return true when the file's real path is inside the folder's real path
     */
    private static boolean isInside(final File file, final File root) {
        return Try.of(() -> file.getCanonicalFile().toPath().startsWith(root.getCanonicalFile().toPath()))
                .getOrElse(false);
    }

    /** Resolve normalized cache paths without rendering missing intermediate images. */
    private File cachedResult(final List<ImageFilter> filters, final File source,
            final Map<String, String[]> parameters, final boolean shared) {
        File path = source;
        for (final ImageFilter filter : filters) {
            final File sharedInput = shared && !path.equals(source) && !valid(path)
                    ? toSharedFile(path) : null;
            try {
                path = filter.cachePath(path, valid(sharedInput) ? sharedInput : path, parameters);
            } catch (RuntimeException e) {
                // Retry under the permit so a failed metadata read can trigger recovery.
                return null;
            }
            // shortcut: a cold node can miss a shared final result; cache intermediate metadata if needed.
            if (path == null) {
                return null;
            }
        }
        if (valid(path)) {
            return path;
        }
        final File sharedResult = shared ? toSharedFile(path) : null;
        return valid(sharedResult) ? sharedResult : null;
    }

    /** Ignore absent, empty, or incomplete cache files. */
    private static boolean valid(final File file) {
        return file != null && file.isFile() && file.length() >= MIN_VALID_FILE_LENGTH;
    }

    /**
     * Maps a locally-generated rendition (under {@link ConfigUtils#getDotGeneratedPath()}, i.e.
     * dotsecure) to its counterpart in the shared store ({@link ConfigUtils#getDotGeneratedSharedPath()}),
     * preserving the {@code inode[0]/inode[1]/hashedName} layout. Returns {@code null} when the file is
     * not under the local dotGenerated root (e.g. a re-transform of an already-generated file).
     */
    private File toSharedFile(final File localFinal) {
        return toSharedFile(localFinal, ConfigUtils.getDotGeneratedPath(), ConfigUtils.getDotGeneratedSharedPath());
    }

    /**
     * Pure path mapping (package-visible for tests): rebases {@code localFinal} from {@code localBase}
     * onto {@code sharedBase}, preserving the trailing {@code inode[0]/inode[1]/hashedName} segment.
     * Returns {@code null} when {@code localFinal} is not under {@code localBase}.
     */
    static File toSharedFile(final File localFinal, final String localBase, final String sharedBase) {
        if (localFinal == null) {
            return null;
        }
        try {
            final String base = new File(localBase).getCanonicalPath();
            final String full = localFinal.getCanonicalPath();
            // Match on a directory boundary so a sibling like ".../dotGenerated2/x" is not rebased
            // against base ".../dotGenerated".
            final String prefix = base.endsWith(File.separator) ? base : base + File.separator;
            if (!full.startsWith(prefix)) {
                return null;
            }
            return new File(sharedBase + full.substring(base.length()));
        } catch (IOException e) {
            Logger.warnAndDebug(ImageFilterExporter.class, "unable to map rendition to shared store: " + e.getMessage(), e);
            return null;
        }
    }

    /** Renditions currently being published, keyed by absolute shared path, to dedupe concurrent copies. */
    private static final Set<String> publishInFlight = ConcurrentHashMap.newKeySet();

    /**
     * Fire-and-forget copy of a finished rendition to the shared store on a virtual thread so the
     * serving request returns immediately. A no-op if the rendition is already published, or if another
     * thread is already publishing this exact target (which also bounds the spawned threads to one per
     * distinct rendition rather than one per request).
     */
    private void publishToShared(final File localFinal) {
        final File shared = toSharedFile(localFinal);
        if (shared == null || localFinal == null || !localFinal.exists()) {
            return;
        }
        if (shared.exists() && shared.length() >= MIN_VALID_FILE_LENGTH) {
            return;
        }
        final String key = shared.getAbsolutePath();
        if (!publishInFlight.add(key)) {
            return;
        }
        // staged inside the shared rendition store, so the final move is a rename on the same mount;
        // BinaryCleanupJob sweeps this folder, so a copy abandoned by a killed process is removed
        final File sharedTmpDir = new File(ConfigUtils.getDotGeneratedSharedStagingPath());
        Thread.ofVirtual().name("dotGenerated-share").start(() -> {
            try {
                copyToShared(localFinal, shared, sharedTmpDir);
            } finally {
                publishInFlight.remove(key);
            }
        });
    }

    /**
     * Stages {@code localFinal} into {@code sharedTmpDir} and atomically moves it onto {@code shared},
     * so concurrent readers never observe a partial file.
     *
     * <p>{@code sharedTmpDir} <b>must live on the same filesystem (the shared mount) as
     * {@code shared}</b>: the move is attempted as an {@link StandardCopyOption#ATOMIC_MOVE} and only
     * a same-filesystem rename can satisfy that. The caller passes
     * {@link ConfigUtils#getDotGeneratedSharedStagingPath()}, a folder inside the shared rendition store
     * that {@code BinaryCleanupJob} sweeps. The staged file is uniquely named (so two cluster instances
     * cannot collide) and is removed if the publish fails.</p>
     */
    static void copyToShared(final File localFinal, final File shared, final File sharedTmpDir) {
        Path tmp = null;
        try {
            Files.createDirectories(shared.toPath().getParent());
            final Path tmpDir = Files.createDirectories(sharedTmpDir.toPath());
            tmp = Files.createTempFile(tmpDir, shared.getName() + "_", ".tmp");
            Files.copy(localFinal.toPath(), tmp, StandardCopyOption.REPLACE_EXISTING);
            moveIntoPlace(tmp, shared.toPath());
            tmp = null; // moved; nothing to clean up
            Logger.debug(ImageFilterExporter.class, () -> "published rendition to shared store: " + shared);
        } catch (Exception e) {
            Logger.warnAndDebug(ImageFilterExporter.class,
                    "failed to publish rendition to shared store " + shared + ": " + e.getMessage(), e);
        } finally {
            if (tmp != null) {
                final Path orphan = tmp;
                Try.run(() -> Files.deleteIfExists(orphan));
            }
        }
    }

    /**
     * Moves {@code tmp} onto {@code target} atomically, replacing any previous file. Staging and target
     * share the shared store's filesystem, so the move is a rename; only if a folder inside the store is
     * mounted separately does it fall back to a non-atomic replace.
     *
     * @param tmp the fully written staging file
     * @param target the published rendition
     * @throws IOException if the file cannot be moved
     */
    private static void moveIntoPlace(final Path tmp, final Path target) throws IOException {
        try {
            Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public String getName() {
        return "Image Filter Exporter";
    }

    public String getPathMapping() {
        return "image";
    }

    public String getDescription() {
        return "Specify filters to run a source image through";
    }

}

/*
 * Copyright (c) 2026 dotCMS LLC
 * Use of this software is governed by the Business Source License included
 * in the LICENSE file found at in the root directory of software.
 * SPDX-License-Identifier: BUSL-1.1
 */
package com.dotcms.enterprise.publishing.bundlers;

import com.dotcms.mock.response.DotCMSMockResponse;
import com.dotcms.mock.response.MockHttpCaptureResponse;
import com.dotcms.mock.response.MockHttpStatusResponse;
import com.dotcms.publishing.DotBundleException;
import com.dotcms.publishing.output.BundleOutput;
import java.io.File;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.servlet.http.HttpServletResponse;
import org.apache.commons.io.FileUtils;

/** Captures a servlet result before creating its static bundle entry. */
final class ServletBundleEntry {

    private ServletBundleEntry() {
    }

    @FunctionalInterface
    interface Render {
        /** Writes to the staged response instead of directly to the bundle. */
        void render(HttpServletResponse response) throws Exception;
    }

    /** Stages on disk so large assets do not consume heap and overload cannot leave an empty entry. */
    static void write(final BundleOutput bundle, final File target, final Render render) throws Exception {
        final Path staged = Files.createTempFile("static-bundle-", ".tmp");
        try {
            try (OutputStream body = Files.newOutputStream(staged)) {
                // Route getWriter() and getOutputStream() to the same staged body.
                final DotCMSMockResponse base = new DotCMSMockResponse();
                base.setOutputStream(new MockHttpCaptureResponse(base, body).getOutputStream());
                final HttpServletResponse response = new MockHttpStatusResponse(base);
                render.render(response);
                final int status = response.getStatus();
                if (status == HttpServletResponse.SC_SERVICE_UNAVAILABLE) {
                    throw new DotBundleException("Image generation at capacity (HTTP " + status
                            + "); start a new publish");
                }
            }
            try (OutputStream entry = bundle.addFile(target)) {
                Files.copy(staged, entry);
            }
        } finally {
            FileUtils.deleteQuietly(staged.toFile());
        }
    }
}

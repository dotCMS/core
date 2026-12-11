package com.dotcms.rendering.velocity.util;

import com.dotmarketing.exception.DotRuntimeException;
import java.util.ArrayDeque;
import java.util.Deque;

/** Owns resources opened by tools during one Velocity render. */
public final class VelocityRenderScope implements AutoCloseable {

    private static final ScopedValue<VelocityRenderScope> CURRENT = ScopedValue.newInstance();

    private Deque<AutoCloseable> resources;

    private VelocityRenderScope() {
    }

    /** Runs a render with its own resources, restoring the outer scope on nested renders. */
    public static void render(final Runnable action) {
        try (final var scope = new VelocityRenderScope()) {
            ScopedValue.where(CURRENT, scope).run(action);
        }
    }

    /** Opens a resource only inside a render and closes it when that render ends. */
    public static <T extends AutoCloseable, E extends Exception> T open(
            final ScopedValue.CallableOp<T, E> opener) throws E {
        if (!CURRENT.isBound()) {
            throw new IllegalStateException("No active Velocity render");
        }

        final VelocityRenderScope scope = CURRENT.get();
        if (scope.resources == null) {
            scope.resources = new ArrayDeque<>();
        }

        final T resource = opener.call();
        scope.resources.push(resource);
        return resource;
    }

    /** Closes every resource, even if an earlier close failed. */
    @Override
    public void close() {
        if (resources == null) {
            return;
        }

        DotRuntimeException failure = null;
        while (!resources.isEmpty()) {
            try {
                resources.pop().close();
            } catch (Exception e) {
                if (failure == null) {
                    failure = new DotRuntimeException("Could not close a Velocity render resource", e);
                } else {
                    failure.addSuppressed(e);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
    }
}

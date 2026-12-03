package com.dotcms.rendering.velocity.util;

import com.dotcms.rendering.velocity.services.VelocityType;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Names the one object that template code running on this thread may change. Content, site, container, template,
 * folder and identifier objects are read-only in templates (see
 * {@link org.apache.velocity.util.introspection.SecureUberspector}); a workflow action is the exception, because its
 * Velocity is written to change the content the action is processing.
 *
 * <p>The object is fixed when the scope opens, so template code cannot point the scope at another object. Scopes
 * nest: opening one hides the one before it until it is closed, so an action that fires another workflow gets the
 * outer content back afterwards. Open a scope with try-with-resources so it is closed on every path and never outlives
 * the call on a pooled thread.
 */
public final class TemplateEditableObject implements AutoCloseable {

    /** Stands in for a scope opened with no object, which allows nothing. */
    private static final Object NONE = new Object();

    private static final ThreadLocal<Deque<Object>> SCOPES = new ThreadLocal<>();

    private boolean closed;

    private TemplateEditableObject() {
    }

    /**
     * Opens a scope in which template code on this thread may change the given object, and no other.
     *
     * @param editable the object template code may change; {@code null} allows nothing
     * @return the scope, to close when the call that runs the template code ends
     */
    public static TemplateEditableObject open(final Object editable) {
        Deque<Object> scopes = SCOPES.get();
        if (scopes == null) {
            scopes = new ArrayDeque<>();
            SCOPES.set(scopes);
        }
        scopes.push(editable == null ? NONE : editable);
        return new TemplateEditableObject();
    }

    /**
     * Opens a scope that allows nothing for a resource whose Velocity was written by whoever edited a container,
     * template, page, content item, field, content type or site (see {@link VelocityType#isBuiltFromStoredObject()}).
     * A file read by path, such as a {@code .vtl} file a workflow script names, keeps the caller's scope, so this
     * returns {@code null}, which try-with-resources accepts.
     *
     * @param resourcePath the path of the resource about to be rendered
     * @return the scope to close when the resource has rendered, or {@code null} when none is needed
     */
    public static TemplateEditableObject openForResource(final String resourcePath) {
        return isStoredObjectResource(resourcePath) ? open(null) : null;
    }

    /**
     * Tells whether a resource's Velocity was built from an object edited in dotCMS rather than read from a file.
     *
     * @param resourcePath the resource's path, or a template name, which may be {@code null}
     * @return {@code true} for a container, template, page, content item, field, content type or site resource
     */
    public static boolean isStoredObjectResource(final String resourcePath) {
        return resourcePath != null && VelocityType.resolveVelocityType(resourcePath).isBuiltFromStoredObject();
    }

    /**
     * Tells whether template code on this thread may change the object: it must be the very object the innermost open
     * scope names.
     *
     * @param object the object a template is about to change
     * @return {@code true} if the innermost scope names this instance
     */
    public static boolean isEditable(final Object object) {
        final Deque<Object> scopes = SCOPES.get();
        return object != null && scopes != null && scopes.peek() == object;
    }

    /**
     * Tells whether the innermost open scope on this thread was opened with no object. Code that evaluates Velocity
     * written by someone other than the workflow script, such as a field's value, opens such a scope, so this is
     * {@code true} while that Velocity runs, even inside a workflow action.
     *
     * @return {@code true} if the innermost scope allows nothing; {@code false} if it names an object or none is open
     */
    public static boolean isNothingEditable() {
        final Deque<Object> scopes = SCOPES.get();
        return scopes != null && scopes.peek() == NONE;
    }

    /**
     * Closes this scope, which makes the scope opened before it the innermost again.
     */
    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        final Deque<Object> scopes = SCOPES.get();
        if (scopes != null) {
            scopes.pop();
            if (scopes.isEmpty()) {
                SCOPES.remove();
            }
        }
    }
}

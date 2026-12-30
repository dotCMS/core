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

    /** Set while a resource or a cached macro is parsed and initialised: how what it defines runs when called. */
    private static final ThreadLocal<DefinedScope> RECORDED_SCOPE = new ThreadLocal<>();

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
     * Tells whether any scope is open on this thread, editable or not.
     *
     * @return {@code true} if a scope is open
     */
    public static boolean isScopeOpen() {
        return SCOPES.get() != null;
    }

    /**
     * How a macro or a deferred block ({@code #define}, the body handed to a block macro) runs when it is called,
     * decided once where its text came from (see {@link #scopeOfDefinition(String)}): it behaves as the code that
     * defined it would have behaved if reached directly.
     */
    public enum DefinedScope {

        /**
         * Defined by Velocity built from a stored object, or by Velocity that ran with nothing editable, such as a
         * field's value or text run through {@code #evaluate}: it always runs with nothing editable.
         */
        READ_ONLY("readOnly"),

        /**
         * Defined by a string evaluated with no scope open, such as a scripting endpoint's file or a workflow action's
         * condition:
         * called with no scope open it runs as that code did; called inside a scope it runs with nothing editable.
         */
        NO_SCOPE("noScope"),

        /**
         * Defined by a file read by path or by the workflow script's own text: it keeps the caller's scope.
         */
        CALLER("callerScope");

        private final String cacheValue;

        DefinedScope(final String cacheValue) {
            this.cacheValue = cacheValue;
        }

        /**
         * Returns how the shared macro cache records this decision.
         *
         * @return the recorded value
         */
        public String cacheValue() {
            return cacheValue;
        }

        /**
         * Reads a decision the shared macro cache recorded. A missing or unknown value is {@link #READ_ONLY}, since
         * nothing tells where the macro was defined.
         *
         * @param cacheValue the recorded value, or {@code null}
         * @return the decision
         */
        public static DefinedScope fromCacheValue(final String cacheValue) {
            for (final DefinedScope scope : values()) {
                if (scope.cacheValue.equals(cacheValue)) {
                    return scope;
                }
            }
            return READ_ONLY;
        }

        /**
         * Opens the scope a call to code defined this way runs in, if it needs one: nothing editable for
         * {@link #READ_ONLY}, and for {@link #NO_SCOPE} when the caller runs inside a scope.
         *
         * @return the scope to close when the call returns, or {@code null}, which try-with-resources accepts
         */
        public TemplateEditableObject openForCall() {
            return this == READ_ONLY || (this == NO_SCOPE && isScopeOpen()) ? open(null) : null;
        }
    }

    /**
     * Decides, when a macro or a deferred block is defined, how it runs when it is called. The answer depends on where
     * its text came from, never on where it is later called:
     * <ul>
     *   <li>A resource dotCMS parses by path decides by the resource, for its own text only (see
     *   {@link #defineMacrosFrom(String)}): one built from a stored object is {@link DefinedScope#READ_ONLY}; a file
     *   such as a {@code .vtl} is {@link DefinedScope#CALLER}, whatever scope it happened to be loaded in.</li>
     *   <li>A macro restored from the shared macro cache gets the decision recorded with it (see
     *   {@link #defineMacros(DefinedScope)}).</li>
     *   <li>A string, which cannot say who wrote it, decides by the scope it runs in: inside a scope that names an
     *   object, which is how a workflow action runs its own script, {@link DefinedScope#CALLER}; inside a scope that
     *   allows nothing, {@link DefinedScope#READ_ONLY}; with no scope open, {@link DefinedScope#NO_SCOPE}.</li>
     * </ul>
     *
     * @param sourceTemplate the name of the template or resource that defines it, which may be {@code null}
     * @return how it runs when it is called
     */
    public static DefinedScope scopeOfDefinition(final String sourceTemplate) {
        final DefinedScope recorded = RECORDED_SCOPE.get();
        if (recorded != null) {
            return recorded;
        }
        if (isStoredObjectResource(sourceTemplate)) {
            return DefinedScope.READ_ONLY;
        }
        final Deque<Object> scopes = SCOPES.get();
        if (scopes == null) {
            return DefinedScope.NO_SCOPE;
        }
        return scopes.peek() == NONE ? DefinedScope.READ_ONLY : DefinedScope.CALLER;
    }

    /**
     * Fixes, until the returned handle is closed, how macros and deferred blocks defined on this thread run. Used
     * only while code is parsed and initialised, never while it renders, so a string the code evaluates when it runs
     * is still decided by the string rule.
     *
     * @param scope the decision for what is defined meanwhile
     * @return the handle that restores the previous decision when closed
     */
    public static MacroSource defineMacros(final DefinedScope scope) {
        final DefinedScope previous = RECORDED_SCOPE.get();
        RECORDED_SCOPE.set(scope);
        return () -> {
            if (previous == null) {
                RECORDED_SCOPE.remove();
            } else {
                RECORDED_SCOPE.set(previous);
            }
        };
    }

    /**
     * Same as {@link #defineMacros(DefinedScope)}, deciding by the resource being initialised: read-only for a
     * resource built from a stored object, the caller's scope for a file read by path.
     *
     * @param resourcePath the path of the resource being initialised
     * @return the handle that restores the previous decision when closed
     */
    public static MacroSource defineMacrosFrom(final String resourcePath) {
        return defineMacros(isStoredObjectResource(resourcePath) ? DefinedScope.READ_ONLY : DefinedScope.CALLER);
    }

    /** Ends a {@link #defineMacros(DefinedScope)} decision; closing it throws nothing. */
    @FunctionalInterface
    public interface MacroSource extends AutoCloseable {

        /** Restores the decision that applied before. */
        @Override
        void close();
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

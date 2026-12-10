package com.dotcms.observability.logging;

import java.util.ArrayList;
import java.util.List;
import org.immutables.value.Value;

/**
 * A shipped log profile: a named set of packages and classes for one feature area, all set to DEBUG while the
 * profile is on. Read from {@code log-profiles.json} by {@link LogProfileCatalog}.
 */
@Value.Immutable
public interface LogProfile {

    /** The expected log volume while the profile is on. */
    enum Volume {
        LOW,
        MODERATE,
        HIGH
    }

    /**
     * Returns the profile id.
     *
     * @return the id, for example {@code indexing}
     */
    String id();

    /**
     * Returns the message key of the profile's name.
     *
     * @return {@code observability.profile.<id>.name}
     */
    String nameKey();

    /**
     * Returns the message key of the profile's one-sentence description.
     *
     * @return {@code observability.profile.<id>.description}
     */
    String descriptionKey();

    /**
     * Returns the expected log volume.
     *
     * @return the volume
     */
    Volume volume();

    /**
     * Returns the packages the profile sets to DEBUG, each with every class below it.
     *
     * @return the package names
     */
    List<String> packages();

    /**
     * Returns the single classes the profile sets to DEBUG.
     *
     * @return the class names
     */
    List<String> classes();

    /**
     * Returns every name the profile changes: the packages, then the classes.
     *
     * @return the names
     */
    @Value.Derived
    default List<String> names() {
        final List<String> names = new ArrayList<>(packages());
        names.addAll(classes());
        return List.copyOf(names);
    }

    /**
     * Returns the number of loggers the profile changes.
     *
     * @return the number of packages plus classes
     */
    @Value.Derived
    default int loggerCount() {
        return packages().size() + classes().size();
    }
}

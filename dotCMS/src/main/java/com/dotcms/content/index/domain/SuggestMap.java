package com.dotcms.content.index.domain;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The suggestions of a search, keyed by suggester name, as templates read them. It stays the map
 * {@code $estool.raw} users walk ({@code $r.suggest.mySuggest.get(0).text}) and also answers what
 * Elasticsearch's {@code Suggest} offered: {@code getSuggestion(name)}, and iterating it yields
 * suggestions that know their {@code name} and {@code entries} (#38914).
 *
 * <p>Built as a copy for Velocity; the neutral response keeps its own map. Option scores that came
 * from a {@code float} (Elasticsearch reports them that way) are given back as a {@link Float}, so
 * they print as Elasticsearch printed them ({@code 0.8}, not {@code 0.800000011920929}).</p>
 */
public final class SuggestMap extends LinkedHashMap<String, Object> {

    private static final long serialVersionUID = 1L;

    /**
     * Copies {@code suggest}, turning each suggestion's entry list into a {@link SuggestionList}.
     *
     * @param suggest the neutral suggest map; {@code null} means none
     */
    public SuggestMap(final Map<String, Object> suggest) {
        if (suggest == null) {
            return;
        }
        suggest.forEach((name, value) -> put(name,
                value instanceof List ? new SuggestionList(name, entriesOf((List<?>) value)) : value));
    }

    /**
     * The suggestion of one suggester, as {@code Suggest.getSuggestion(name)} returned it.
     *
     * @param name the suggester name declared in the query
     * @return the suggestion, or {@code null} when there is none by that name
     */
    public SuggestionList getSuggestion(final String name) {
        final Object value = get(name);
        return value instanceof SuggestionList ? (SuggestionList) value : null;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> entriesOf(final List<?> entries) {
        final List<Object> copy = new ArrayList<>(entries.size());
        for (final Object entry : entries) {
            if (!(entry instanceof Map)) {
                copy.add(entry);
                continue;
            }
            final Map<String, Object> entryCopy = new LinkedHashMap<>((Map<String, Object>) entry);
            final Object options = entryCopy.get("options");
            if (options instanceof List) {
                final List<Object> optionsCopy = new ArrayList<>();
                for (final Object option : (List<Object>) options) {
                    optionsCopy.add(option instanceof Map ? optionOf((Map<String, Object>) option) : option);
                }
                entryCopy.put("options", optionsCopy);
            }
            copy.add(entryCopy);
        }
        return copy;
    }

    private static Map<String, Object> optionOf(final Map<String, Object> option) {
        final SuggestOption copy = new SuggestOption(option);
        final Object score = copy.get("score");
        if (score instanceof Double) {
            final double value = (Double) score;
            final float narrowed = (float) value;
            // a double that is exactly a widened float came from Elasticsearch's float score
            if (Double.isFinite(value) && (double) narrowed == value) {
                copy.put("score", narrowed);
            }
        }
        return copy;
    }

    /**
     * One suggester's entries. It is the list itself (so {@code .get(0)} and {@code .size()} keep
     * working) and also answers {@code name} and {@code entries}, as Elasticsearch's
     * {@code Suggestion} did.
     */
    /**
     * One suggestion option. Its entries are {@code text} and {@code score}, as before #38766, so a
     * serializer that walks the map ({@code $json.generate}, Jackson) prints the same option. The
     * captured {@code highlighted} and {@code freq} are kept out of the entries and read through
     * {@link #getHighlighted()} and {@link #getFreq()}, which Velocity resolves before the map
     * lookup ({@code $option.highlighted}, {@code $option.freq}).
     */
    public static final class SuggestOption extends LinkedHashMap<String, Object> {

        private static final long serialVersionUID = 1L;

        private final transient Object highlighted;
        private final transient Object freq;

        /**
         * Copies an option map, moving {@code highlighted} and {@code freq} out of the entries.
         *
         * @param option the neutral option map
         */
        public SuggestOption(final Map<String, Object> option) {
            super(option);
            this.highlighted = remove("highlighted");
            this.freq = remove("freq");
        }

        /** @return the highlighted text of a phrase suggestion, or {@code null} */
        public Object getHighlighted() {
            return highlighted;
        }

        /** @return the document frequency of a term suggestion, or {@code null} */
        public Object getFreq() {
            return freq;
        }
    }

    public static final class SuggestionList extends ArrayList<Object> {

        private static final long serialVersionUID = 1L;

        private final String name;

        /**
         * @param name    the suggester name
         * @param entries the suggestion entries
         */
        public SuggestionList(final String name, final Collection<?> entries) {
            super(entries);
            this.name = name;
        }

        /** @return the suggester name declared in the query */
        public String getName() {
            return name;
        }

        /** @return the entries, one per analyzed term of the suggested text */
        public List<Object> getEntries() {
            return this;
        }
    }
}

package com.dotcms.rest.api.v1.observability;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.dotcms.observability.logging.ChangeKind;
import com.dotcms.observability.logging.ChangeOrigin;
import com.dotcms.observability.logging.ChangeStatus;
import com.dotcms.observability.logging.Confirmation;
import com.dotcms.observability.logging.ImmutableConfirmation;
import com.dotcms.observability.logging.ImmutableLoggerState;
import com.dotcms.observability.logging.ImmutableLoggingChange;
import com.dotcms.observability.logging.ImmutableLoggingChangeRecord;
import com.dotcms.observability.logging.ImmutableNodeConfirmation;
import com.dotcms.observability.logging.LevelSource;
import com.dotcms.observability.logging.LoggingChange;
import com.dotcms.observability.logging.LoggingChangeNote;
import com.dotcms.observability.logging.LoggingChangeRecord;
import com.dotcms.observability.logging.NodeConfirmation;
import com.dotcms.observability.logging.RecordAction;
import com.dotcms.rest.api.v1.DotObjectMapperProvider;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import org.junit.Test;

/**
 * Tests the mapping from the logging model to the views of {@code /api/v1/observability/logging}: the field names of
 * data-model.md section 3, the times as ISO-8601 text, the cap on extensions, the three notes and the rule that no
 * view carries an email address.
 */
public class ObservabilityLoggingResourceTest {

    private static final Instant CREATED = Instant.parse("2026-12-09T14:00:00Z");
    private static final ObjectMapper MAPPER = DotObjectMapperProvider.getInstance().getDefaultObjectMapper();

    private static LoggingChange profileChange() {
        return ImmutableLoggingChange.builder().id("c-7f3e").sequence(41).version(42).kind(ChangeKind.PROFILE)
                .profileId("sign-in").names(List.of("com.dotcms.auth", "com.dotcms.rest.WebResource")).level("DEBUG")
                .origin(ChangeOrigin.PORTLET).createdBy("dotcms.org.1").createdByName("Admin User").createdAt(CREATED)
                .endsAt(Instant.parse("2026-12-09T14:30:00Z")).status(ChangeStatus.ACTIVE).build();
    }

    /**
     * Given: an ACTIVE profile change with a confirmation.
     * When:  it is mapped to a view and written as JSON.
     * Then:  {@code id} is {@code changeId}, {@code kind} is {@code type}, {@code status} is {@code state}, the
     *        creator is {@code createdBy {userId, name}}, times are ISO-8601 text, and the latest allowed end is the
     *        first turn-on plus 240 minutes.
     */
    @Test
    public void loggingChangeView_mapsTheFields() throws Exception {
        final Confirmation confirmation = ImmutableConfirmation.builder().changeId("c-7f3e").version(42).requested(2)
                .confirmed(1).complete(false).waitedMillis(10_000)
                .addNodes(ImmutableNodeConfirmation.builder().serverId("a1").name("node-1").self(true)
                        .state(NodeConfirmation.State.CONFIRMED).confirmedAt(CREATED).build())
                .addNodes(ImmutableNodeConfirmation.builder().serverId("b2").name("node-2").self(false)
                        .state(NodeConfirmation.State.NOT_CONFIRMED).build())
                .build();

        final JsonNode json = MAPPER.valueToTree(
                LoggingChangeView.from(profileChange(), ConfirmationView.from(confirmation)));

        assertEquals("c-7f3e", json.get("changeId").asText());
        assertEquals("PROFILE", json.get("type").asText());
        assertEquals("sign-in", json.get("profileId").asText());
        assertEquals("ACTIVE", json.get("state").asText());
        assertEquals("PORTLET", json.get("origin").asText());
        assertEquals("DEBUG", json.get("level").asText());
        assertEquals(2, json.get("names").size());
        assertEquals("dotcms.org.1", json.get("createdBy").get("userId").asText());
        assertEquals("Admin User", json.get("createdBy").get("name").asText());
        assertEquals("2026-12-09T14:00:00Z", json.get("createdAt").asText());
        assertEquals("2026-12-09T14:30:00Z", json.get("endsAt").asText());
        assertEquals("2026-12-09T18:00:00Z", json.get("latestAllowedEndsAt").asText());
        assertTrue(json.get("endedBy").isNull());
        assertTrue(json.get("endedAt").isNull());

        final JsonNode confirmationJson = json.get("confirmation");
        assertEquals(42, confirmationJson.get("version").asLong());
        assertEquals(2, confirmationJson.get("requested").asInt());
        assertFalse(confirmationJson.get("complete").asBoolean());
        assertEquals("CONFIRMED", confirmationJson.get("nodes").get(0).get("state").asText());
        assertEquals("2026-12-09T14:00:00Z", confirmationJson.get("nodes").get(0).get("confirmedAt").asText());
        assertTrue(confirmationJson.get("nodes").get(1).get("confirmedAt").isNull());
        assertEquals(Set.of("changeId", "type", "profileId", "names", "level", "state", "origin", "createdBy",
                "createdAt", "endsAt", "latestAllowedEndsAt", "endedBy", "endedAt", "confirmation"), fieldNames(json));
    }

    /**
     * Given: the active changes and the time the answer was built.
     * When:  the answer of {@code GET /changes/active} is written as JSON.
     * Then:  it carries {@code generatedAt} as ISO-8601 text beside the list, so the portlet can take its clock
     *        offset from the server's clock, as the health and metrics answers allow.
     */
    @Test
    public void activeChangesAnswer_carriesTheTimeItWasBuilt() {
        final Instant generatedAt = Instant.parse("2026-12-09T14:00:00.120Z");

        final JsonNode json = MAPPER.valueToTree(new ResponseEntityLoggingChangesView(
                List.of(LoggingChangeView.from(profileChange(), null)), generatedAt));

        assertEquals("2026-12-09T14:00:00.120Z", json.get("generatedAt").asText());
        assertEquals(1, json.get("entity").size());
        assertEquals("c-7f3e", json.get("entity").get(0).get("changeId").asText());
    }

    /**
     * Given: an until-restart level change, and a turned-off one.
     * When:  each is mapped.
     * Then:  {@code endsAt} is null for the first, and the second carries {@code endedBy {userId, name}} and
     *        {@code endedAt}.
     */
    @Test
    public void loggingChangeView_untimedAndTurnedOff() {
        final LoggingChange untimed = ImmutableLoggingChange.copyOf(profileChange()).withKind(ChangeKind.LEVEL)
                .withProfileId(Optional.empty()).withLevel("WARN").withEndsAt(Optional.empty());
        final JsonNode untimedJson = MAPPER.valueToTree(LoggingChangeView.from(untimed, null));
        assertTrue(untimedJson.get("endsAt").isNull());
        assertTrue(untimedJson.get("confirmation").isNull());

        final LoggingChange off = ImmutableLoggingChange.copyOf(profileChange()).withStatus(ChangeStatus.TURNED_OFF)
                .withEndedBy("dotcms.org.2").withEndedByName("Second Admin")
                .withEndedAt(Instant.parse("2026-12-09T14:10:00Z"));
        final JsonNode offJson = MAPPER.valueToTree(LoggingChangeView.from(off, null));
        assertEquals("TURNED_OFF", offJson.get("state").asText());
        assertEquals("dotcms.org.2", offJson.get("endedBy").get("userId").asText());
        assertEquals("Second Admin", offJson.get("endedBy").get("name").asText());
        assertEquals("2026-12-09T14:10:00Z", offJson.get("endedAt").asText());
    }

    /**
     * Given: an EXTENDED record entry and an ENDED_BY_TIME entry.
     * When:  each is mapped.
     * Then:  {@code kind} is {@code type}, the actor is {@code by {userId, name}}, {@code occurred_at} is {@code at}
     *        and {@code old_ends_at} is {@code previousEndsAt}; the ENDED_BY_TIME entry has no {@code by}.
     */
    @Test
    public void changeRecordEntryView_mapsTheFields() {
        final LoggingChangeRecord extended = ImmutableLoggingChangeRecord.builder().id(91).changeId("c-7f3e")
                .action(RecordAction.EXTENDED).kind(ChangeKind.PROFILE).profileId("sign-in")
                .names(List.of("com.dotcms.auth")).level("DEBUG").actorId("dotcms.org.2").actorName("Second Admin")
                .origin(ChangeOrigin.PORTLET).occurredAt(Instant.parse("2026-12-09T14:20:00Z"))
                .endsAt(Instant.parse("2026-12-09T15:30:00Z")).oldEndsAt(Instant.parse("2026-12-09T14:30:00Z"))
                .serverId("a1").build();

        final JsonNode json = MAPPER.valueToTree(ChangeRecordEntryView.from(extended));

        assertEquals(91, json.get("id").asLong());
        assertEquals("c-7f3e", json.get("changeId").asText());
        assertEquals("EXTENDED", json.get("action").asText());
        assertEquals("PROFILE", json.get("type").asText());
        assertEquals("dotcms.org.2", json.get("by").get("userId").asText());
        assertEquals("Second Admin", json.get("by").get("name").asText());
        assertEquals("2026-12-09T14:20:00Z", json.get("at").asText());
        assertEquals("2026-12-09T15:30:00Z", json.get("endsAt").asText());
        assertEquals("2026-12-09T14:30:00Z", json.get("previousEndsAt").asText());
        assertEquals(Set.of("id", "changeId", "action", "type", "profileId", "names", "level", "origin", "by", "at",
                "endsAt", "previousEndsAt"), fieldNames(json));

        final LoggingChangeRecord ended = ImmutableLoggingChangeRecord.copyOf(extended)
                .withAction(RecordAction.ENDED_BY_TIME).withActorId(Optional.empty()).withActorName(Optional.empty())
                .withOrigin(ChangeOrigin.SYSTEM).withOldEndsAt(Optional.empty());
        final JsonNode endedJson = MAPPER.valueToTree(ChangeRecordEntryView.from(ended));
        assertTrue(endedJson.get("by").isNull());
        assertEquals("SYSTEM", endedJson.get("origin").asText());
    }

    /**
     * Given: a logger held by two changes, and an inherited one.
     * When:  their states are mapped with the active changes.
     * Then:  {@code effectiveLevel} is {@code level}, and {@code changeId} and {@code profileId} come from the first
     *        (highest sequence) holding change; the inherited one has neither and names where it inherits from.
     */
    @Test
    public void loggerStateView_takesTheFirstHoldingChange() {
        final LoggingChange profile = profileChange();
        final LoggingChange person = ImmutableLoggingChange.copyOf(profileChange()).withId("c-person")
                .withKind(ChangeKind.LEVEL).withProfileId(Optional.empty()).withSequence(50);
        final Map<String, LoggingChange> active = Map.of(profile.id(), profile, person.id(), person);

        final JsonNode held = MAPPER.valueToTree(LoggerStateView.from(ImmutableLoggerState.builder()
                .name("com.dotcms.auth").effectiveLevel("DEBUG").ownLevel("DEBUG").source(LevelSource.PROFILE)
                .holdingChangeIds(List.of("c-7f3e", "c-person")).isProtected(false).build(), active));
        assertEquals("DEBUG", held.get("level").asText());
        assertEquals("DEBUG", held.get("ownLevel").asText());
        assertEquals("PROFILE", held.get("source").asText());
        assertEquals("c-7f3e", held.get("changeId").asText());
        assertEquals("sign-in", held.get("profileId").asText());
        assertFalse(held.get("protected").asBoolean());

        final JsonNode inherited = MAPPER.valueToTree(LoggerStateView.from(ImmutableLoggerState.builder()
                .name("com.dotcms.auth.Foo").effectiveLevel("DEBUG").source(LevelSource.INHERITED)
                .inheritedFrom("com.dotcms.auth").isProtected(false).build(), active));
        assertTrue(inherited.get("changeId").isNull());
        assertTrue(inherited.get("profileId").isNull());
        assertTrue(inherited.get("ownLevel").isNull());
        assertEquals("com.dotcms.auth", inherited.get("inheritedFrom").asText());
        assertEquals(Set.of("name", "level", "ownLevel", "source", "profileId", "changeId", "inheritedFrom",
                "protected"), fieldNames(inherited));
    }

    /**
     * Given: the three notes a write can carry.
     * When:  their message keys are looked up in Language.properties.
     * Then:  each exists with the text of the contract.
     */
    @Test
    public void notes_haveTheContractTexts() throws Exception {
        final Properties language = new Properties();
        try (Reader reader = Files.newBufferedReader(
                Paths.get("src/main/webapp/WEB-INF/messages/Language.properties"), StandardCharsets.UTF_8)) {
            language.load(reader);
        }
        assertEquals("The security, admin and activity loggers were left unchanged.",
                language.getProperty(LoggingChangeNote.PROTECTED_LEFT_UNCHANGED.messageKey()));
        assertEquals("A profile is holding this logger; your change takes precedence, and the profile will not change"
                        + " it back.",
                language.getProperty(LoggingChangeNote.HELD_BY_PROFILE.messageKey()));
        assertEquals("This change lasts until it is changed back or the node restarts. A lasting change belongs in the"
                        + " logging configuration.",
                language.getProperty(LoggingChangeNote.UNTIL_RESTART.messageKey()));
    }

    /**
     * Given: views built from a change, a record entry and a confirmation whose users have email addresses on file.
     * When:  they are written as JSON.
     * Then:  no field is called email and no value holds an at sign: the views carry user ids and names only.
     */
    @Test
    public void noView_carriesAnEmailAddress() throws Exception {
        final String json = MAPPER.writeValueAsString(List.of(
                LoggingChangeView.from(profileChange(), null),
                ChangeRecordEntryView.from(ImmutableLoggingChangeRecord.builder().id(1).changeId("c-7f3e")
                        .action(RecordAction.TURNED_ON).kind(ChangeKind.PROFILE).names(List.of("com.dotcms.auth"))
                        .actorId("dotcms.org.1").actorName("Admin User").origin(ChangeOrigin.PORTLET)
                        .occurredAt(CREATED).build())));

        assertFalse(json, json.toLowerCase().contains("email"));
        assertFalse(json, json.contains("@"));
        assertEquals(Set.of("userId", "name"), fieldNames(MAPPER.valueToTree(new UserRefView("u", "n"))));
        assertNull(UserRefView.of(null, null));
    }

    private static Set<String> fieldNames(final JsonNode node) {
        final Set<String> names = new TreeSet<>();
        final Iterator<String> it = node.fieldNames();
        it.forEachRemaining(names::add);
        return names;
    }
}

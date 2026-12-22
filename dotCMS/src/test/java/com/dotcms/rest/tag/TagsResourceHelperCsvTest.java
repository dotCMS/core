package com.dotcms.rest.tag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.dotcms.rest.api.MultiPartUtils;
import com.dotmarketing.beans.Host;
import com.dotmarketing.portlets.contentlet.business.HostAPI;
import com.dotmarketing.portlets.folders.business.FolderAPI;
import com.dotmarketing.tag.business.TagAPI;
import com.liferay.portal.model.User;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Collectors;
import javax.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedConstruction;

import com.dotmarketing.tag.model.Tag;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Tests how {@link TagsResourceHelper} writes a tag name into a CSV export cell, and that an
 * exported cell reads back to the same name through the import's quote removal.
 */
class TagsResourceHelperCsvTest {

    /**
     * Given a tag name whose first character is a spreadsheet operator ({@code =}, {@code +},
     * {@code -}, {@code @}), when it is written as a CSV cell, then the cell starts with a single
     * quote followed by the unchanged name.
     */
    @Test
    void leadingOperatorCharacterIsPrefixed() {
        assertEquals("'=2+5", TagsResourceHelper.toCsvCell("=2+5"));
        assertEquals("'+total", TagsResourceHelper.toCsvCell("+total"));
        assertEquals("'-draft", TagsResourceHelper.toCsvCell("-draft"));
        assertEquals("'@team", TagsResourceHelper.toCsvCell("@team"));
    }

    /**
     * Given a tag name whose first character is a tab or a carriage return, when it is written as
     * a CSV cell, then the cell starts with a single quote followed by the unchanged name.
     */
    @Test
    void leadingControlCharacterIsPrefixed() {
        assertEquals("'\tname", TagsResourceHelper.toCsvCell("\tname"));
        assertEquals("'\rname", TagsResourceHelper.toCsvCell("\rname"));
    }

    /**
     * Given a plain tag name, when it is written as a CSV cell, then it is unchanged.
     */
    @Test
    void plainNameIsUnchanged() {
        assertEquals("Marketing", TagsResourceHelper.toCsvCell("Marketing"));
    }

    /**
     * Given a tag name holding double quotes, when it is written as a CSV cell, then each double
     * quote is doubled.
     */
    @Test
    void doubleQuotesAreDoubled() {
        assertEquals("say \"\"hi\"\"", TagsResourceHelper.toCsvCell("say \"hi\""));
    }

    /**
     * Given a tag name holding an operator character after its first character, when it is
     * written as a CSV cell, then it is unchanged.
     */
    @Test
    void operatorAfterFirstCharacterIsUnchanged() {
        assertEquals("a=b", TagsResourceHelper.toCsvCell("a=b"));
        assertEquals("x-y", TagsResourceHelper.toCsvCell("x-y"));
        assertEquals("team@", TagsResourceHelper.toCsvCell("team@"));
    }

    /**
     * Given an empty or missing tag name, when it is written as a CSV cell, then the cell is
     * empty.
     */
    @Test
    void emptyAndNullGiveEmptyCell() {
        assertEquals("", TagsResourceHelper.toCsvCell(""));
        assertEquals("", TagsResourceHelper.toCsvCell(null));
    }

    /**
     * Given a tag name that starts with an operator and holds double quotes, when it is written
     * as a CSV cell, then it gets the leading single quote and its double quotes are doubled.
     */
    @Test
    void prefixedNameStillDoublesQuotes() {
        assertEquals("'=say \"\"x\"\"", TagsResourceHelper.toCsvCell("=say \"x\""));
    }

    /**
     * Given tag names written as CSV cells by the export, when each cell is read back with the
     * import's quote removal, then the original name comes back, the added prefix included.
     */
    @Test
    void exportedNameImportsBackUnchanged() {
        for (final String name : new String[] {"=2+5", "-draft", "@team", "Marketing"}) {
            final String cell = TagsResourceHelper.toCsvCell(name);
            assertEquals(name, TagsResourceHelper.removeQuotes("\"" + cell + "\""));
        }
        assertEquals("'-draft", TagsResourceHelper.toCsvCell("-draft"));
    }

    /**
     * Given tags whose names start with an operator, a plain name and a quoted name, when the
     * tags are written as a CSV export, then each name cell goes through the same cell rules and
     * plain Host IDs are written unchanged.
     */
    @Test
    void csvExportWritesEachNameThroughTheCellRules() throws IOException {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();

        TagsResourceHelper.writeTagsAsCsv(output, List.of(
                tag("=2+5", "SYSTEM_HOST"),
                tag("Marketing", "SYSTEM_HOST"),
                tag("say \"hi\"", "48190c8c-42c4-46af-8d1a-0cd5db894797")));

        final String[] lines = output.toString(StandardCharsets.UTF_8).split("\\R");
        assertEquals("\"Tag Name\",\"Host ID\"", lines[0]);
        assertEquals("\"'=2+5\",\"SYSTEM_HOST\"", lines[1]);
        assertEquals("\"Marketing\",\"SYSTEM_HOST\"", lines[2]);
        assertEquals("\"say \"\"hi\"\"\",\"48190c8c-42c4-46af-8d1a-0cd5db894797\"", lines[3]);
        assertEquals(4, lines.length);
    }

    /**
     * Given a tag whose Host ID starts with a spreadsheet operator, when the tags are written as a
     * CSV export, then the Host ID cell gets the same leading single quote as a name cell.
     */
    @Test
    void csvExportWritesTheHostIdThroughTheCellRules() throws IOException {
        final ByteArrayOutputStream output = new ByteArrayOutputStream();

        TagsResourceHelper.writeTagsAsCsv(output, List.of(tag("Marketing", "=2+5")));

        final String[] lines = output.toString(StandardCharsets.UTF_8).split("\\R");
        assertEquals("\"Marketing\",\"'=2+5\"", lines[1]);
    }

    /**
     * Given a file written by the CSV export, when the import reads it, then each tag is created
     * with its original name and site, and the header row creates nothing.
     */
    @Test
    void exportedFileImportsBackToTheSameNames(@TempDir final Path dir) throws Exception {
        final List<String> names = List.of("=2+5", "-draft", "@team", "\tname", "Marketing");
        final Path file = dir.resolve("tags.csv");
        try (OutputStream output = Files.newOutputStream(file)) {
            TagsResourceHelper.writeTagsAsCsv(output,
                    names.stream().map(name -> tag(name, Host.SYSTEM_HOST)).collect(Collectors.toList()));
        }

        final TagAPI tagAPI = mock(TagAPI.class);
        final HostAPI hostAPI = mock(HostAPI.class);
        final User user = mock(User.class);
        final Host site = mock(Host.class);
        when(site.getIdentifier()).thenReturn(Host.SYSTEM_HOST);
        when(hostAPI.find(Host.SYSTEM_HOST, user, true)).thenReturn(site);
        when(tagAPI.getTagAndCreate(anyString(), anyString(), anyString())).thenReturn(new Tag());

        final TagsResourceHelper.TagImportResult result;
        try (MockedConstruction<MultiPartUtils> ignored = mockConstruction(MultiPartUtils.class)) {
            result = new TagsResourceHelper(tagAPI, hostAPI, mock(FolderAPI.class))
                    .importTagsInternal(file.toFile(), user, mock(HttpServletRequest.class));
        }

        final ArgumentCaptor<String> created = ArgumentCaptor.forClass(String.class);
        verify(tagAPI, times(names.size()))
                .getTagAndCreate(created.capture(), eq(""), eq(Host.SYSTEM_HOST));
        assertEquals(names, created.getAllValues());
        assertEquals(names.size(), result.successCount);
        assertEquals(0, result.errors.size());
    }

    private static Tag tag(final String name, final String hostId) {
        final Tag tag = new Tag();
        tag.setTagName(name);
        tag.setHostId(hostId);
        return tag;
    }
}

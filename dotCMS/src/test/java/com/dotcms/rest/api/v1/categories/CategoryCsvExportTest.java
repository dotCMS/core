package com.dotcms.rest.api.v1.categories;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.dotcms.repackage.com.csvreader.CsvReader;
import com.dotcms.rest.InitDataObject;
import com.dotcms.rest.WebResource;
import com.dotmarketing.portlets.categories.business.CategoryAPI;
import com.dotmarketing.portlets.categories.model.Category;
import com.liferay.portal.model.User;
import java.io.PrintWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.List;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for the CSV body written by {@link CategoriesResource#export}.
 */
class CategoryCsvExportTest {

    /**
     * Runs the export over the given rows and returns the body it wrote.
     *
     * @param rows the rows the API returns for the top level
     * @return the response body
     */
    private String export(final List<Category> rows) throws Exception {
        final WebResource webResource = mock(WebResource.class);
        final CategoryAPI categoryAPI = mock(CategoryAPI.class);
        final User user = mock(User.class);
        final InitDataObject initData = mock(InitDataObject.class);
        final HttpServletRequest request = mock(HttpServletRequest.class);
        final HttpServletResponse response = mock(HttpServletResponse.class);
        final StringWriter body = new StringWriter();

        when(initData.getUser()).thenReturn(user);
        when(webResource.init(isNull(), eq(request), eq(response), anyBoolean(), isNull()))
                .thenReturn(initData);
        when(request.getHeader("X-Requested-With")).thenReturn("XMLHttpRequest");
        when(response.getWriter()).thenReturn(new PrintWriter(body));
        when(categoryAPI.findTopLevelCategories(any(User.class), anyBoolean(), any()))
                .thenReturn(rows);

        new CategoriesResource(webResource, null, null, categoryAPI, null, null, null)
                .export(request, response, null, null);
        return body.toString();
    }

    /**
     * Builds a category with the given text values and sort order.
     */
    private static Category category(final String name, final String key, final String variable,
            final int sort) {
        final Category category = new Category();
        category.setCategoryName(name);
        category.setKey(key);
        category.setCategoryVelocityVarName(variable);
        category.setSortOrder(sort);
        return category;
    }

    /** Each text cell is written as plain text, and every row has the header's four fields. */
    @Test
    void export_writesEachCellAsText() throws Exception {
        final String body = export(List.of(
                category("=HYPERLINK(\"u\",\"c\")", "=1+1", "+v\"x", 0),
                category("Plain", "plain", "plain", 1)));

        assertEquals("\"name\",\"key\",\"variable\",\"sort\"\r\n"
                        + "\"'=HYPERLINK(\"\"u\"\",\"\"c\"\")\",\"'=1+1\",\"'+v\"\"x\",0\r\n"
                        + "\"Plain\",\"plain\",\"plain\",1\r\n",
                body);

        final CsvReader reader = new CsvReader(new StringReader(body));
        reader.readHeaders();
        int rows = 0;
        while (reader.readRecord()) {
            assertEquals(4, reader.getColumnCount());
            rows++;
        }
        assertEquals(2, rows);
    }

    /** With nothing to export, the body is the empty-list message. */
    @Test
    void export_withNoRows_writesEmptyMessage() throws Exception {
        assertEquals("There are no Categories to show\r\n", export(List.of()));
    }
}

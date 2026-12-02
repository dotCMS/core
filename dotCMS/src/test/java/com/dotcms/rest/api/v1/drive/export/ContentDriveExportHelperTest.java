package com.dotcms.rest.api.v1.drive.export;

import static org.junit.Assert.assertEquals;

import com.dotcms.content.export.ContentletCsvWriter;
import com.dotmarketing.util.Config;
import org.junit.After;
import org.junit.Test;

/**
 * Unit tests for how {@link ContentDriveExportHelper} reads its two export limits from the
 * configuration.
 */
public class ContentDriveExportHelperTest {

    /** Leaves the two keys unset, so no test sees what another one configured. */
    @After
    public void clearLimits() {
        Config.setProperty(ContentDriveExportHelper.MAX_ROWS_KEY, null);
        Config.setProperty(ContentDriveExportHelper.MAX_SELECTED_ITEMS_KEY, null);
    }

    /**
     * Method to test: {@link ContentDriveExportHelper#MAX_ROWS_DEFAULT}
     * Given Scenario: The default row limit of the Drive export
     * ExpectedResult: Drive's default row limit is the export limit Content Search uses, 100,000,
     * so both exports stop at the same number (feature parity)
     */
    @Test
    public void test_maxRows_defaultIsTheSharedExportLimit() {
        // One limit for Drive and Content Search, mirroring the index's max_result_window
        assertEquals(100_000, ContentletCsvWriter.MAX_EXPORT_ROWS);
        assertEquals(ContentletCsvWriter.MAX_EXPORT_ROWS, ContentDriveExportHelper.MAX_ROWS_DEFAULT);
    }

    /**
     * Method to test: {@link ContentDriveExportHelper#maxRows()}
     * Given Scenario: The row limit is not set, set to a positive number, to zero and to a
     *                 negative number
     * ExpectedResult: The configured number when it is positive; the default otherwise, so a
     * misconfigured value never makes every export "over the limit" (FR-010)
     */
    @Test
    public void test_maxRows_fallsBackToTheDefaultWhenNotPositive() {
        assertEquals(ContentDriveExportHelper.MAX_ROWS_DEFAULT,
                ContentDriveExportHelper.maxRows());

        Config.setProperty(ContentDriveExportHelper.MAX_ROWS_KEY, 5);
        assertEquals(5, ContentDriveExportHelper.maxRows());

        Config.setProperty(ContentDriveExportHelper.MAX_ROWS_KEY, 0);
        assertEquals(ContentDriveExportHelper.MAX_ROWS_DEFAULT,
                ContentDriveExportHelper.maxRows());

        Config.setProperty(ContentDriveExportHelper.MAX_ROWS_KEY, -3);
        assertEquals(ContentDriveExportHelper.MAX_ROWS_DEFAULT,
                ContentDriveExportHelper.maxRows());
    }

    /**
     * Method to test: {@link ContentDriveExportHelper#maxSelectedItems()}
     * Given Scenario: The selection limit is not set, set to a positive number and set to zero
     * ExpectedResult: The configured number when it is positive; 60 otherwise, and it never
     * borrows the row limit's value (FR-004a)
     */
    @Test
    public void test_maxSelectedItems_isIndependentOfTheRowLimit() {
        Config.setProperty(ContentDriveExportHelper.MAX_ROWS_KEY, 100);
        assertEquals(ContentDriveExportHelper.MAX_SELECTED_ITEMS_DEFAULT,
                ContentDriveExportHelper.maxSelectedItems());

        Config.setProperty(ContentDriveExportHelper.MAX_SELECTED_ITEMS_KEY, 2);
        assertEquals(2, ContentDriveExportHelper.maxSelectedItems());

        Config.setProperty(ContentDriveExportHelper.MAX_SELECTED_ITEMS_KEY, 0);
        assertEquals(ContentDriveExportHelper.MAX_SELECTED_ITEMS_DEFAULT,
                ContentDriveExportHelper.maxSelectedItems());
    }
}

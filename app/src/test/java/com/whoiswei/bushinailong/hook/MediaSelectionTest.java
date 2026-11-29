package com.whoiswei.bushinailong.hook;

import org.junit.Test;
import static org.junit.Assert.*;

public final class MediaSelectionTest {
    @Test public void addsThePredicateBeforeProjectionWithoutExtraBindArguments() {
        String sql = MediaSelection.excludeScreenshots("_id = ? OR _id = ?");
        assertTrue(sql.startsWith("(_id = ? OR _id = ?) AND ("));
        assertEquals(2, sql.chars().filter(c -> c == '?').count());
        assertTrue(sql.contains("_display_name IS NULL"));
        assertTrue(sql.contains("relative_path IS NULL"));
    }

    @Test public void coversFolderOnlyNamesAndCommonSeparators() {
        String sql = MediaSelection.excludeScreenshots(null);
        assertTrue(sql.contains("REPLACE(relative_path"));
        assertTrue(sql.contains("'%screen\\_shot%'"));
        assertTrue(sql.contains("'%screen\\_capture%'"));
        assertTrue(sql.contains("ESCAPE '\\'"));
        assertTrue(sql.contains("\u622a\u5716"));
        assertEquals(sql, MediaSelection.excludeScreenshots(" "));
    }

    @Test public void acceptsNestedConditionsAndQuotedLiterals() {
        for (String sql : new String[] {"(_id = ? OR (_id = ? AND mime_type = ?))",
                "_display_name = 'a) -- b''c'", "\"_display_name\" = 'x;/*x*/'",
                "[_id] = ?", "`_id` = ?", "(_id > 0)"}) {
            assertTrue(MediaSelection.excludeScreenshots(sql).contains(" AND "));
        }
    }

    @Test public void rejectsSelectionFragmentsThatCouldEscapeThePrivacyPredicate() {
        for (String sql : new String[] {"1) OR 1 --", "1 -- ignored", "1 /* ignored */",
                "1; SELECT 1", "(_id = ?", "_id = 'unclosed", "_id = [unclosed", "1\u0000"}) {
            assertThrows(sql, IllegalArgumentException.class, () -> MediaSelection.excludeScreenshots(sql));
        }
    }
}

package com.whoiswei.bushinailong.hook;

import java.util.ArrayList;
import java.util.List;

/** Filter before projection, aggregation and LIMIT, without changing the caller's result schema. */
final class MediaSelection {
    private static final String EXCLUDE = exclusion();
    private MediaSelection() {}

    static String excludeScreenshots(String selection) {
        if (selection == null || selection.isBlank()) return EXCLUDE;
        validateExpression(selection);
        return "(" + selection + ") AND (" + EXCLUDE + ")";
    }

    private static String exclusion() {
        List<String> columns = new ArrayList<>();
        for (String column : new String[] {"_display_name", "relative_path"}) {
            List<String> tests = new ArrayList<>();
            for (String pattern : new String[] {"screenshot", "screen_shot", "screen_capture",
                    "screencapture", "\u622a\u5c4f", "\u622a\u56fe", "\u622a\u5716",
                    "\u64f7\u53d6\u756b\u9762"}) {
                String escaped = pattern.replace("_", "\\_");
                tests.add("LOWER(REPLACE(REPLACE(" + column + ", '-', '_'), ' ', '_')) NOT LIKE '%"
                        + escaped + "%' ESCAPE '\\'");
            }
            columns.add("(" + column + " IS NULL OR (" + String.join(" AND ", tests) + "))");
        }
        return String.join(" AND ", columns);
    }

    // A caller-supplied fragment must not close our parentheses or comment out the privacy predicate.
    private static void validateExpression(String sql) {
        int depth = 0;
        char quote = 0;
        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    if (quote != ']' && i + 1 < sql.length() && sql.charAt(i + 1) == quote) i++;
                    else quote = 0;
                }
                continue;
            }
            if (c == '\'' || c == '"' || c == '`' || c == '[') quote = c == '[' ? ']' : c;
            else if (c == '(') depth++;
            else if (c == ')' && --depth < 0) throw new IllegalArgumentException("Unbalanced media selection");
            else if (c == ';' || c == '\0' || i + 1 < sql.length()
                    && (c == '-' && sql.charAt(i + 1) == '-' || c == '/' && sql.charAt(i + 1) == '*')) {
                throw new IllegalArgumentException("Unsafe media selection fragment");
            }
        }
        if (quote != 0 || depth != 0) throw new IllegalArgumentException("Incomplete media selection");
    }
}

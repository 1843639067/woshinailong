package com.whoiswei.bushinailong.hook;

import android.database.Cursor;
import android.database.CursorWrapper;
import java.util.Arrays;

final class ScreenshotCursor extends CursorWrapper {
    private final int[] rows;
    private int position = -1;

    private ScreenshotCursor(Cursor source, int[] rows) {
        super(source);
        this.rows = rows;
        source.moveToPosition(-1);
    }

    static Cursor filter(Cursor source) {
        int[] columns = {
                source.getColumnIndex("_display_name"),
                source.getColumnIndex("relative_path"),
                source.getColumnIndex("_data")
        };
        if (columns[0] < 0 && columns[1] < 0 && columns[2] < 0) return source;
        int oldPosition = source.getPosition();
        int count = source.getCount();
        int[] rows = new int[count];
        int visible = 0;
        try {
            for (int i = 0; i < count; i++) {
                if (!source.moveToPosition(i)) break;
                boolean screenshot = false;
                for (int column : columns) {
                    if (column >= 0 && !source.isNull(column)
                            && ScreenshotNames.isScreenshot(source.getString(column))) {
                        screenshot = true;
                        break;
                    }
                }
                if (!screenshot) rows[visible++] = i;
            }
            if (visible == count) {
                source.moveToPosition(oldPosition);
                return source;
            }
            return new ScreenshotCursor(source, Arrays.copyOf(rows, visible));
        } catch (Throwable error) {
            source.moveToPosition(oldPosition);
            throw error;
        }
    }

    @Override public int getCount() { return rows.length; }
    @Override public int getPosition() { return position; }
    @Override public boolean moveToPosition(int next) {
        if (next < 0) {
            position = -1;
            super.moveToPosition(-1);
            return false;
        }
        if (next >= rows.length) {
            position = rows.length;
            super.moveToPosition(super.getCount());
            return false;
        }
        if (!super.moveToPosition(rows[next])) return false;
        position = next;
        return true;
    }
    @Override public boolean move(int offset) { return moveToPosition(position + offset); }
    @Override public boolean moveToFirst() { return moveToPosition(0); }
    @Override public boolean moveToLast() { return moveToPosition(rows.length - 1); }
    @Override public boolean moveToNext() { return moveToPosition(position + 1); }
    @Override public boolean moveToPrevious() { return moveToPosition(position - 1); }
    @Override public boolean isFirst() { return rows.length > 0 && position == 0; }
    @Override public boolean isLast() { return rows.length > 0 && position == rows.length - 1; }
    @Override public boolean isBeforeFirst() { return rows.length == 0 || position == -1; }
    @Override public boolean isAfterLast() { return rows.length == 0 || position == rows.length; }
    @Override public boolean requery() {
        // The row map belongs to one query snapshot; callers must issue a fresh query.
        return false;
    }
}

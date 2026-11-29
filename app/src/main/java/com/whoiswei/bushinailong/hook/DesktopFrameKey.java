package com.whoiswei.bushinailong.hook;

/** A desktop must never be reused across users, rotations, or recreated displays. */
record DesktopFrameKey(int width, int height, int rotation, int user, long displayLayer) {
    boolean valid() {
        return width > 0 && height > 0 && (long) width * height <= 8_388_608L
                && rotation >= 0 && rotation <= 3 && user >= 0 && displayLayer >= 0;
    }

    boolean accepts(DesktopFrameKey current) {
        return valid() && current != null && current.valid() && equals(current);
    }
}

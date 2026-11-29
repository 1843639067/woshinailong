package com.whoiswei.bushinailong.hook;

import java.util.Locale;

public final class ScreenshotNames {
    private ScreenshotNames() {}

    public static boolean isScreenshot(String text) {
        if (text == null) return false;
        String value = text.toLowerCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        return value.contains("screenshot") || value.contains("screen_shot")
                || value.contains("screen_capture") || value.contains("screencapture")
                || value.contains("\u622a\u5c4f") || value.contains("\u622a\u56fe")
                || value.contains("\u622a\u5716") || value.contains("\u64f7\u53d6\u756b\u9762");
    }

    public static boolean isMediaImages(String authority, String path) {
        if (!isMediaAuthority(authority) || path == null) return false;
        String[] parts = path.split("/");
        if (parts.length < 3 || !parts[0].isEmpty() || parts[1].isEmpty()) return false;
        int item;
        if ("file".equals(parts[2])) item = 3;
        else if (parts.length >= 4 && "images".equals(parts[2]) && "media".equals(parts[3])) item = 4;
        else return false;
        return parts.length == item || parts.length == item + 1 && digits(parts[item]);
    }

    static boolean isMediaItem(String authority, String path) {
        return isMediaImages(authority, path) && digits(path.substring(path.lastIndexOf('/') + 1));
    }

    static boolean isMediaObserver(String authority, String path) {
        if (!isMediaAuthority(authority)) return false;
        if (path == null || path.isEmpty() || "/".equals(path)) return true;
        String[] parts = path.split("/");
        return parts.length == 2 || parts.length == 3 && "images".equals(parts[2])
                || isMediaImages(authority, path);
    }

    private static boolean isMediaAuthority(String authority) {
        if ("media".equals(authority)) return true;
        if (authority == null) return false;
        int separator = authority.indexOf('@');
        return separator > 0 && digits(authority.substring(0, separator))
                && "media".equals(authority.substring(separator + 1));
    }

    private static boolean digits(String value) {
        if (value.isEmpty()) return false;
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) < '0' || value.charAt(i) > '9') return false;
        }
        return true;
    }
}

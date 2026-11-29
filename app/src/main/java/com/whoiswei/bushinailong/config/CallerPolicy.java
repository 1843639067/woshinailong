package com.whoiswei.bushinailong.config;

public final class CallerPolicy {
    private CallerPolicy() {}

    public static boolean isPrivileged(int callerUid, int ownerUid) {
        return callerUid == 1000 || callerUid == ownerUid;
    }

    public static boolean canRead(int callerUid, int ownerUid, String requested, String[] packages) {
        if (isPrivileged(callerUid, ownerUid)) return true;
        if (requested == null || packages == null) return false;
        for (String name : packages) {
            if (requested.equals(name)) return true;
        }
        return false;
    }
}

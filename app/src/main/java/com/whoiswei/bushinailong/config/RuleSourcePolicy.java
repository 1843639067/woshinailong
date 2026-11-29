package com.whoiswei.bushinailong.config;

/** Private provider data wins over a possibly stale framework publication. */
public final class RuleSourcePolicy {
    private RuleSourcePolicy() {}

    public static Rule select(Rule provider, Rule snapshot, Rule previous, boolean providerWasRead) {
        if (provider != null) return provider;
        if (providerWasRead) {
            if (previous == null) return null;
            // Removing a security flag requires agreement when the authority is unavailable.
            if (snapshot == null) return Rule.fromBits(previous.bits() & ~(64 | 128));
            // An unavailable authority may delay disabling, but must not discard a newly enabled guard.
            return new Rule(previous.privacy || snapshot.privacy, previous.security || snapshot.security,
                    previous.hideCapture || snapshot.hideCapture, previous.foreground || snapshot.foreground,
                    previous.legacyObserver || snapshot.legacyObserver,
                    previous.security ? previous.white : snapshot.white,
                    previous.disableSecure && snapshot.disableSecure,
                    previous.superCapture && snapshot.superCapture);
        }
        return snapshot != null ? snapshot : previous;
    }
}

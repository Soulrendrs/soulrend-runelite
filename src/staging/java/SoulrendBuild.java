package com.soulrend;

/**
 * Staging-only replacement selected by Gradle -PstagingBuild.
 * Located at the source-root level so the main variant can be excluded by its relative path.
 * Compile-time constants isolate the RuneLite config proxy and plugin directory, not just HTTP.
 */
public final class SoulrendBuild {
    public static final boolean STAGING_ONLY = true;
    public static final String CONFIG_GROUP = "soulrendbingo-staging";
    public static final String INTERNAL_NAME = "soulrend-bingo-staging";
    public static final String SITE_HOST = "staging.soulrend.events";

    private SoulrendBuild() { }
}

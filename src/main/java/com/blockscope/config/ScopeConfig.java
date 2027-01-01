package com.blockscope.config;

import java.io.File;

/** Central file layout: config/BlockScope/{settings.json, favorites.json, profiles/*.json}. */
public final class ScopeConfig {
    public static final String DIR_NAME = "BlockScope";
    private static volatile File rootDir;
    private static volatile File profilesDir;

    private ScopeConfig() {
    }

    public static synchronized void init(File modConfigurationDirectory) {
        File root = new File(modConfigurationDirectory, DIR_NAME);
        if (!root.isDirectory()) {
            root.mkdirs();
        }
        rootDir = root;
        File profiles = new File(root, "profiles");
        if (!profiles.isDirectory()) {
            profiles.mkdirs();
        }
        profilesDir = profiles;
    }

    public static File root() {
        return rootDir;
    }

    public static File profilesDir() {
        return profilesDir;
    }

    public static File settingsFile() {
        return new File(rootDir, "settings.json");
    }

    public static File favoritesFile() {
        return new File(rootDir, "favorites.json");
    }

    public static boolean ready() {
        return rootDir != null && profilesDir != null;
    }
}

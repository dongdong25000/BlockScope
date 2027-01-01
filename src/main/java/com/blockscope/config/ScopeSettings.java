package com.blockscope.config;

import java.io.File;

import com.blockscope.profile.Defaults;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

/** Global BlockScope settings persisted to config/BlockScope/settings.json. */
public class ScopeSettings {
    public static final String MODE_XRAY = "XRAY";
    public static final String MODE_OUTLINE = "OUTLINE";
    public static final String MODE_TRUEVIEW = "TRUEVIEW";

    public static final int MIN_RANGE = 8;
    public static final int MAX_RANGE = 512;
    public static final int MIN_OUTLINE_WIDTH = 1;
    public static final int MAX_OUTLINE_WIDTH = 6;

    private static final Logger LOGGER = LogManager.getLogger("BlockScope");

    public boolean enabled = false;
    public String mode = MODE_OUTLINE;
    public int scanRange = 64;
    public int outlineWidth = 2;
    public int defaultColor = 0x00E5FF;
    public boolean showTargetNames = false;
    public boolean scanToast = true;
    public boolean debug = false;
    public boolean autoRotatePreview = true;
    public boolean optifineCompat = true;
    public int rescanIntervalTicks = 40;
    public int maxRenderTargets = 8192;
    public String activeProfile = Defaults.DEFAULT_PROFILE_NAME;

    public static ScopeSettings load(File file) {
        ScopeSettings s = new ScopeSettings();
        if (file != null && file.isFile()) {
            try {
                Reader r = new InputStreamReader(new FileInputStream(file), "UTF-8");
                ScopeSettings loaded = new Gson().fromJson(r, ScopeSettings.class);
                r.close();
                if (loaded != null) {
                    s = loaded;
                }
            } catch (Throwable t) {
                LOGGER.warn("[BlockScope] Failed to read settings.json, using defaults: " + t);
            }
        }
        s.validate();
        return s;
    }

    public void validate() {
        if (!MODE_XRAY.equals(mode) && !MODE_OUTLINE.equals(mode) && !MODE_TRUEVIEW.equals(mode)) {
            mode = MODE_OUTLINE;
        }
        scanRange = clamp(scanRange, MIN_RANGE, MAX_RANGE);
        outlineWidth = clamp(outlineWidth, MIN_OUTLINE_WIDTH, MAX_OUTLINE_WIDTH);
        defaultColor &= 0xFFFFFF;
        rescanIntervalTicks = clamp(rescanIntervalTicks, 10, 400);
        maxRenderTargets = clamp(maxRenderTargets, 64, 65536);
        if (activeProfile == null || activeProfile.trim().isEmpty()) {
            activeProfile = Defaults.DEFAULT_PROFILE_NAME;
        }
    }

    public boolean save(File file) {
        try {
            validate();
            File parent = file.getParentFile();
            if (parent != null && !parent.isDirectory()) {
                parent.mkdirs();
            }
            File tmp = new File(file.getAbsolutePath() + ".tmp");
            Writer w = new OutputStreamWriter(new FileOutputStream(tmp), "UTF-8");
            Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
            gson.toJson(this, w);
            w.close();
            if (file.exists()) {
                file.delete();
            }
            return tmp.renameTo(file);
        } catch (Throwable t) {
            LOGGER.warn("[BlockScope] Failed to save settings.json: " + t);
            return false;
        }
    }

    public static int clamp(int v, int min, int max) {
        return v < min ? min : (v > max ? max : v);
    }
}

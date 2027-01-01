package com.blockscope.profile;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.blockscope.config.ScopeSettings;
import com.blockscope.selection.TargetEntry;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

/** Loads/saves profile JSON files under config/BlockScope/profiles. */
public class ProfileManager {
    private static final Logger LOGGER = LogManager.getLogger("BlockScope");

    private final File dir;
    private final LinkedHashMap<String, Profile> profiles = new LinkedHashMap<String, Profile>();
    private final Map<String, File> files = new LinkedHashMap<String, File>();
    private int lastLoadFailures;

    public ProfileManager(File dir) {
        this.dir = dir;
        if (!dir.isDirectory()) {
            dir.mkdirs();
        }
        reload();
    }

    public int getLastLoadFailures() {
        return lastLoadFailures;
    }

    public synchronized void reload() {
        profiles.clear();
        files.clear();
        lastLoadFailures = 0;
        File[] list = dir.listFiles();
        if (list != null) {
            java.util.Arrays.sort(list, new java.util.Comparator<File>() {
                @Override
                public int compare(File a, File b) {
                    return a.getName().compareToIgnoreCase(b.getName());
                }
            });
            for (File f : list) {
                if (!f.isFile() || !f.getName().toLowerCase(Locale.ROOT).endsWith(".json")) {
                    continue;
                }
                try {
                    Profile p;
                    Reader r = new InputStreamReader(new FileInputStream(f), "UTF-8");
                    try {
                        p = new Gson().fromJson(r, Profile.class);
                    } finally {
                        r.close();
                    }
                    if (p == null) {
                        throw new IllegalStateException("empty profile");
                    }
                    if (p.targets == null) {
                        p.targets = new ArrayList<TargetEntry>();
                    }
                    if (p.name == null || p.name.trim().isEmpty()) {
                        p.name = f.getName().substring(0, f.getName().length() - 5);
                    }
                    if (profiles.containsKey(p.name)) {
                        p.name = p.name + " (" + (profiles.size() + 1) + ")";
                    }
                    sanitizeProfile(p);
                    profiles.put(p.name, p);
                    files.put(p.name, f);
                } catch (Throwable t) {
                    lastLoadFailures++;
                    LOGGER.warn("[BlockScope] Skipping unreadable profile file " + f.getName() + ": " + t);
                }
            }
        }
        if (profiles.isEmpty()) {
            Profile def = Defaults.defaultProfile();
            profiles.put(def.name, def);
            files.put(def.name, new File(dir, "default.json"));
            save(def);
        }
    }

    private void sanitizeProfile(Profile p) {
        List<TargetEntry> clean = new ArrayList<TargetEntry>();
        for (TargetEntry e : p.targets) {
            if (e == null || e.registry == null || e.registry.trim().isEmpty()) {
                continue;
            }
            e.registry = e.registry.trim();
            if (e.metas == null) {
                e.metas = new java.util.LinkedHashSet<Integer>();
            }
            if (!e.allMetas && e.metas.isEmpty()) {
                e.allMetas = true;
            }
            e.color &= 0xFFFFFF;
            clean.add(e);
        }
        p.targets = clean;
        if (!ScopeSettings.MODE_XRAY.equals(p.mode) && !ScopeSettings.MODE_OUTLINE.equals(p.mode)
            && !ScopeSettings.MODE_TRUEVIEW.equals(p.mode)) {
            p.mode = ScopeSettings.MODE_OUTLINE;
        }
        p.scanRange = ScopeSettings.clamp(p.scanRange, ScopeSettings.MIN_RANGE, ScopeSettings.MAX_RANGE);
        p.outlineWidth = ScopeSettings.clamp(p.outlineWidth, ScopeSettings.MIN_OUTLINE_WIDTH, ScopeSettings.MAX_OUTLINE_WIDTH);
        p.defaultColor &= 0xFFFFFF;
    }

    public synchronized List<Profile> list() {
        return new ArrayList<Profile>(profiles.values());
    }

    public synchronized Profile get(String name) {
        return name == null ? null : profiles.get(name);
    }

    public synchronized boolean exists(String name) {
        return profiles.containsKey(name);
    }

    public synchronized Profile create(String name) {
        String n = uniqueName(name == null || name.trim().isEmpty() ? "新预设" : name.trim());
        Profile p = new Profile(n);
        p.mode = ScopeSettings.MODE_OUTLINE;
        p.scanRange = 64;
        profiles.put(n, p);
        files.put(n, new File(dir, fileNameFor(n)));
        save(p);
        return p;
    }

    public synchronized Profile duplicate(String name) {
        Profile src = profiles.get(name);
        if (src == null) {
            return null;
        }
        String n = uniqueName(src.name + " 副本");
        Profile copy = src.copyWithName(n);
        profiles.put(n, copy);
        files.put(n, new File(dir, fileNameFor(n)));
        save(copy);
        return copy;
    }

    public synchronized boolean rename(String oldName, String newName) {
        Profile p = profiles.get(oldName);
        if (p == null || newName == null) {
            return false;
        }
        String n = newName.trim();
        if (n.isEmpty() || n.equals(oldName) || profiles.containsKey(n)) {
            return false;
        }
        profiles.remove(oldName);
        File oldFile = files.remove(oldName);
        p.name = n;
        profiles.put(n, p);
        File newFile = new File(dir, fileNameFor(n));
        files.put(n, newFile);
        save(p);
        if (oldFile != null && oldFile.isFile() && !oldFile.equals(newFile)) {
            oldFile.delete();
        }
        return true;
    }

    public synchronized boolean delete(String name) {
        if (profiles.size() <= 1) {
            // always keep at least one profile
            return false;
        }
        Profile p = profiles.remove(name);
        if (p == null) {
            return false;
        }
        File f = files.remove(name);
        if (f != null && f.isFile()) {
            f.delete();
        }
        return true;
    }

    public synchronized boolean save(Profile p) {
        if (p == null || p.name == null || p.name.isEmpty()) {
            return false;
        }
        sanitizeProfile(p);
        profiles.put(p.name, p);
        File f = files.get(p.name);
        if (f == null) {
            f = new File(dir, fileNameFor(p.name));
            files.put(p.name, f);
        }
        try {
            File tmp = new File(f.getAbsolutePath() + ".tmp");
            Writer w = new OutputStreamWriter(new FileOutputStream(tmp), "UTF-8");
            Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
            gson.toJson(p, w);
            w.close();
            if (f.exists()) {
                f.delete();
            }
            if (!tmp.renameTo(f)) {
                throw new IllegalStateException("rename failed");
            }
            return true;
        } catch (Throwable t) {
            LOGGER.warn("[BlockScope] Failed to save profile '" + p.name + "': " + t);
            return false;
        }
    }

    private String uniqueName(String base) {
        String n = base;
        int i = 2;
        while (profiles.containsKey(n)) {
            n = base + " " + i;
            i++;
        }
        return n;
    }

    public String fileNameFor(String name) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < name.length() && sb.length() < 48; i++) {
            char c = name.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_' || c == '-') {
                sb.append(c);
            } else if (c >= 0x4E00 && c <= 0x9FFF) {
                sb.append(c);
            } else {
                sb.append('_');
            }
        }
        if (sb.length() == 0) {
            sb.append("profile");
        }
        String base = sb.toString();
        String candidate = base + ".json";
        int i = 2;
        while (new File(dir, candidate).exists() && !files.containsValue(new File(dir, candidate))) {
            candidate = base + "_" + i + ".json";
            i++;
        }
        return candidate;
    }
}

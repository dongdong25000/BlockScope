package com.blockscope.profile;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

/** Favorites live separately from profiles and never auto-enter the xray target list. */
public final class FavoriteStore {
    private static final Logger LOGGER = LogManager.getLogger("BlockScope");

    private FavoriteStore() {
    }

    public static class Data {
        public List<String> favorites = new ArrayList<String>();
    }

    public static List<String> load(File file) {
        Data d = null;
        if (file != null && file.isFile()) {
            try {
                Reader r = new InputStreamReader(new FileInputStream(file), "UTF-8");
                d = new Gson().fromJson(r, Data.class);
                r.close();
            } catch (Throwable t) {
                LOGGER.warn("[BlockScope] Failed to read favorites.json: " + t);
            }
        }
        if (d == null || d.favorites == null) {
            return new ArrayList<String>();
        }
        return d.favorites;
    }

    public static void save(File file, Collection<String> favorites) {
        if (file == null) {
            return;
        }
        try {
            Data d = new Data();
            if (favorites != null) {
                d.favorites.addAll(favorites);
            }
            File parent = file.getParentFile();
            if (parent != null && !parent.isDirectory()) {
                parent.mkdirs();
            }
            Writer w = new OutputStreamWriter(new FileOutputStream(file), "UTF-8");
            new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(d, w);
            w.close();
        } catch (Throwable t) {
            LOGGER.warn("[BlockScope] Failed to save favorites.json: " + t);
        }
    }
}

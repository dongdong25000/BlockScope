package com.blockscope.client.gui;

import java.lang.reflect.Field;

import net.minecraft.client.gui.FontRenderer;

/**
 * Font helpers. Under an English locale the vanilla font renderer defaults to the ASCII sheet
 * which cannot draw CJK; BlockScope temporarily enables its unicode flag (true type font)
 * whenever a string contains non-ASCII characters, then restores the previous state.
 */
public final class UiFont {
    private static Field unicodeField;
    private static boolean fieldFailed;

    private UiFont() {
    }

    private static boolean getUnicode(FontRenderer fr) {
        if (fr == null) {
            return false;
        }
        if (!fieldFailed) {
            try {
                if (unicodeField == null) {
                    Field f = FontRenderer.class.getDeclaredField("field_78294_m");
                    f.setAccessible(true);
                    unicodeField = f;
                }
                return unicodeField.getBoolean(fr);
            } catch (Throwable t) {
                fieldFailed = true;
            }
        }
        return false;
    }

    private static void setUnicode(FontRenderer fr, boolean value) {
        if (fr == null) {
            return;
        }
        try {
            fr.func_78275_b(value);
        } catch (Throwable ignored) {
            // ignore
        }
    }

    public static boolean needsUnicode(String s) {
        if (s == null) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) > 127) {
                return true;
            }
        }
        return false;
    }

    public static int width(FontRenderer fr, String s) {
        if (fr == null || s == null) {
            return 0;
        }
        boolean prev = getUnicode(fr);
        boolean want = needsUnicode(s);
        try {
            if (want && !prev) {
                setUnicode(fr, true);
            }
            return fr.func_78256_a(s);
        } catch (Throwable t) {
            return s.length() * 6;
        } finally {
            if (want && !prev) {
                setUnicode(fr, prev);
            }
        }
    }

    public static int draw(FontRenderer fr, String s, int x, int y, int color) {
        if (fr == null || s == null) {
            return 0;
        }
        boolean prev = getUnicode(fr);
        boolean want = needsUnicode(s);
        try {
            if (want && !prev) {
                setUnicode(fr, true);
            }
            return fr.func_78261_a(s, x, y, color);
        } catch (Throwable t) {
            return 0;
        } finally {
            if (want && !prev) {
                setUnicode(fr, prev);
            }
        }
    }

    public static String trim(FontRenderer fr, String s, int maxWidth) {
        if (fr == null || s == null) {
            return "";
        }
        if (width(fr, s) <= maxWidth) {
            return s;
        }
        String ellipsis = "...";
        int ew = width(fr, ellipsis);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            String next = sb.toString() + s.charAt(i);
            if (width(fr, next) + ew > maxWidth) {
                break;
            }
            sb.append(s.charAt(i));
        }
        return sb.toString() + ellipsis;
    }
}

package com.henry.righteousthoughtbell;

import java.util.Locale;

/** UI language follows the system language: English on English
 *  systems, Chinese otherwise. */
final class Lang {
    static final boolean EN =
            "en".equals(Locale.getDefault().getLanguage());

    private Lang() {
    }

    static String t(String zh, String en) {
        return EN ? en : zh;
    }

    /** Stored default label, shown in the current UI language. */
    static String displayLabel(String label) {
        if (EN && "全球发正念".equals(label)) {
            return "Global session";
        }
        return label;
    }
}

package com.henry.righteousthoughtbell;

import android.content.Context;
import android.os.LocaleList;

import java.util.Locale;

/** UI language: follow system by default (Chinese if Chinese appears
 *  anywhere in the system language list, English on English-only
 *  systems), or forced Chinese / English from the More page. */
final class Lang {
    static final int MODE_AUTO = 0;
    static final int MODE_ZH = 1;
    static final int MODE_EN = 2;

    static boolean EN = systemEnglish();

    private Lang() {
    }

    static void init(Context context) {
        int mode = Store.languageMode(context);
        if (mode == MODE_ZH) {
            EN = false;
        } else if (mode == MODE_EN) {
            EN = true;
        } else {
            EN = systemEnglish();
        }
    }

    private static boolean systemEnglish() {
        LocaleList list = LocaleList.getDefault();
        for (int i = 0; i < list.size(); i++) {
            if ("zh".equals(list.get(i).getLanguage())) {
                return false;
            }
        }
        if (list.size() > 0
                && "en".equals(list.get(0).getLanguage())) {
            return true;
        }
        return "en".equals(Locale.getDefault().getLanguage());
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

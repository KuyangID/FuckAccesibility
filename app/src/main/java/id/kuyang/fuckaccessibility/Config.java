package id.kuyang.fuckaccessibility;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Satu-satunya file yang perlu diubah kalau mau ganti/nambah target.
 * Semua daftar di sini statis, jadi tidak ada I/O atau SharedPreferences di proses target.
 */
public final class Config {

    /** App yang di-hook (TikTok + marketplace, buka komentarnya kalau perlu). */
    public static final List<String> TARGET_APPS = Arrays.asList(
            // --- TikTok / Douyin / TikTok Lite ---
            "com.zhiliaoapp.musically",
            "com.ss.android.ugc.trill",
            "com.ss.android.ugc.aweme",
            "com.zhiliaoapp.musically.go",
            "com.tiktok.lite.go",
            "com.ss.android.ugc.tiktok.lite",
            // --- marketplace ---
            "com.shopee.id",
            "com.tokopedia.tkpd",
            "com.lazada.android"
            // --- contoh lain, hapus komentar sesuai kebutuhan ---
            // "com.instagram.android",
            // "com.google.android.youtube"
    );

    /** Service yang disembunyikan. Cocokkan per prefix package (termasuk sub-package). */
    public static final String[] HIDDEN_PREFIXES = {
            "com.arlosoft.macrodroid",           // MacroDroid (+ UI Interaction)
            "com.balda.touchtask",               // TouchTask
            "com.camel.corp.universalcopy",      // Universal Copy
            "bin.mt.plus.canary",                // MT Manager (accessibility)
            "id.kuyang.terbang",                 // Ngawang
            "net.dinglisch.android.taskerm",     // Tasker
            "com.joaomgcd.autoinput",            // AutoInput
            "com.llamalab.automate"              // Automate
            // app.lawnchair sengaja tidak di-hide (launcher, bukan tool otomasi)
    };

    /** false kalau sudah stabil, biar logcat bersih. */
    public static final boolean DEBUG = false;

    public static final Set<String> TARGET_SET = new HashSet<>(TARGET_APPS);

    public static boolean isHidden(String pkg) {
        if (pkg == null) return false;
        for (String p : HIDDEN_PREFIXES) {
            if (pkg.equals(p) || pkg.startsWith(p + ".")) return true;
        }
        return false;
    }

    private Config() {
    }
}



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

    /** App yang di-hook (TikTok + contoh lain, buka komentarnya kalau perlu). */
    public static final List<String> TARGET_APPS = Arrays.asList(
            // --- TikTok / Douyin ---
            "com.zhiliaoapp.musically",
            "com.ss.android.ugc.trill",
            "com.ss.android.ugc.aweme"
            // --- contoh lain, hapus komentar sesuai kebutuhan ---
            // "com.instagram.android",
            // "com.google.android.youtube",
            // "com.shopee.id"
    );

    /** Service yang disembunyikan. Cocokkan per prefix package (termasuk sub-package). */
    public static final String[] HIDDEN_PREFIXES = {
            "com.macrodroid"
            // "net.dinglisch.android.taskerm",
            // "com.joaomgcd.autoinput",
            // "com.llamalab.automate"
    };

    /** false kalau sudah stabil, biar logcat bersih. */
    public static final boolean DEBUG = true;

    /**
     * true  -> app target benar-benar dibuat percaya bahwa accessibility MATI
     *          (isEnabled/isTouchExplorationEnabled/accessibility_enabled dipaksa false).
     * false -> hanya service kita yang dihapus dari daftar, status accessibility dibiarkan apa adanya.
     */
    public static final boolean FORCE_OFF = false;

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

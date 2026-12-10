package id.kuyang.fuckaccessibility;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.provider.Settings;
import android.view.accessibility.AccessibilityManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

/**
 * Runs INSIDE the target app process only. The real accessibility connection still lives in
 * the automation app's own process, so filtering the list here does not disable the automation.
 *
 * Ganti daftar target/service di {@link Config}.
 */
public class Hook implements IXposedHookLoadPackage {

    private static final String TAG = "FuckAccessibility";

    private static final String KEY_LIST = "enabled_accessibility_services";
    private static final String KEY_ENABLED = "accessibility_enabled";

    private static void log(String msg) {
        XposedBridge.log(TAG + ": " + msg);
    }

    /**
     * Semua akses ke AccessibilityServiceInfo lewat reflection, jadi module tetap compile
     * walau stub SDK tidak mengekspos tipenya.
     */
    private static String pkgOf(Object info) {
        try {
            Object ri = XposedHelpers.callMethod(info, "getResolveInfo");
            if (ri != null) {
                Object si = XposedHelpers.getObjectField(ri, "serviceInfo");
                if (si != null) {
                    Object pn = XposedHelpers.getObjectField(si, "packageName");
                    if (pn instanceof String && !((String) pn).isEmpty()) return (String) pn;
                }
            }
        } catch (Throwable ignored) {
        }
        String id = safeId(info); // "pkg/.Service"
        if (id != null && id.contains("/")) return id.substring(0, id.indexOf('/'));
        return null;
    }

    private static List<?> filter(List<?> in) {
        if (in == null || in.isEmpty()) return in;
        List<Object> out = new ArrayList<>(in.size());
        boolean removed = false;
        for (Object info : in) {
            String pkg = pkgOf(info);
            if (Config.DEBUG) log("  seen pkg=" + pkg + " id=" + safeId(info));
            if (Config.isHidden(pkg)) {
                removed = true;
                if (Config.DEBUG) log("-> hidden: " + pkg + " / " + safeId(info));
                continue;
            }
            out.add(info);
        }
        return removed ? out : in;
    }

    private static String safeId(Object info) {
        try {
            Object id = XposedHelpers.callMethod(info, "getId");
            return id == null ? null : String.valueOf(id);
        } catch (Throwable t) {
            return null;
        }
    }

    private static String filterCsv(String csv) {
        if (csv == null || csv.isEmpty()) return csv;
        StringBuilder sb = new StringBuilder(csv.length());
        boolean removed = false;
        for (String entry : csv.split(":")) {
            if (entry.isEmpty()) continue;
            String pkg = entry.contains("/") ? entry.substring(0, entry.indexOf('/')) : entry;
            if (Config.isHidden(pkg)) {
                removed = true;
                if (Config.DEBUG) log("csv -> hidden: " + entry);
                continue;
            }
            if (sb.length() > 0) sb.append(':');
            sb.append(entry);
        }
        return removed ? sb.toString() : csv;
    }

    @Override
    public void handleLoadPackage(LoadPackageParam lp) {
        if (!Config.TARGET_SET.contains(lp.packageName)) return;
        log("hooked " + lp.packageName);

        try {
            hookManager();
        } catch (Throwable t) {
            log("manager hook failed: " + t);
        }
        try {
            hookSettings();
        } catch (Throwable t) {
            log("settings hook failed: " + t);
        }
    }

    /** Setiap hook didaftarkan sendiri-sendiri: satu method yang tidak ada tidak mematikan sisanya. */
    private void safe(String what, Runnable r) {
        try {
            r.run();
        } catch (Throwable t) {
            if (Config.DEBUG) log("skip " + what + ": " + t);
        }
    }

    private static int isEnabledLogs;
    private static final int ISENABLED_LOG_LIMIT = 40;

    private void hookManager() {
        // New + old API surface that returns service objects.
        safe("enabledList", () -> hookList("getEnabledAccessibilityServiceList", int.class));
        safe("installedList", () -> hookList("getInstalledAccessibilityServiceList"));
        safe("serviceList", () -> hookList("getAccessibilityServiceList", int.class));

        /*
         * isEnabled / isTouchExplorationEnabled dipaksa false HANYA untuk pemanggil app
         * (lihat appCaller()). Pemanggil framework tetap dapat nilai asli supaya event
         * a11y dari View tetap dikirim dan tree tetap bisa dibaca MacroDroid.
         *
         * Catatan lama: getEnabledAccessibilityServiceList(0) di ROM ini selalu kosong,
         * jadi dulu semua service dianggap mati; sekarang list/CSV tetap difilter dan
         * status "mati" hanya disajikan ke kode app.
         */
        safe("isEnabled", () -> XposedHelpers.findAndHookMethod(AccessibilityManager.class, "isEnabled",
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        if (!appCaller()) return;
                        if (Config.DEBUG && isEnabledLogs++ < ISENABLED_LOG_LIMIT) {
                            log("isEnabled -> false (app) real=" + p.getResult() + " <- " + caller());
                        }
                        p.setResult(Boolean.FALSE);
                    }
                }));

        safe("isTouchExplorationEnabled",
                () -> XposedHelpers.findAndHookMethod(AccessibilityManager.class,
                        "isTouchExplorationEnabled",
                        new XC_MethodHook() {
                            @Override
                            protected void afterHookedMethod(MethodHookParam p) {
                                if (!appCaller()) return;
                                if (Config.DEBUG) log("isTouchExplorationEnabled -> false (app)");
                                p.setResult(Boolean.FALSE);
                            }
                        }));
    }

    /**
     * Framework sendiri WAJIB tetap melihat accessibility hidup: View.notifyViewAccessibility
     * StateChangedIfNeeded() berhenti total kalau isEnabled() == false, sehingga tidak ada
     * event yang dikirim ke MacroDroid dan tree jadi tidak terbaca. Jadi nilai asli hanya
     * dipakai kalau pemanggilnya framework; kode app/SDK (detektor TikTok) selalu "mati".
     */
    private static final String[] FRAMEWORK_PREFIXES = {
            "android.", "com.android.internal.", "libcore.", "java.", "javax.", "dalvik.", "sun."
    };

    /**
     * Index frame pertama yang bukan pembungkus hook, atau -1. Kelas Xposed di sini
     * ter-obfuscate ("lNqhBs.HY.SLKNwDykgCxI.XposedBridge"), jadi dicocokkan lewat potongan
     * nama; stub LSPosed pakai "LSPHooker_" dan callback-nya kelas "J". Kalau tidak
     * dilewati, semuanya terbaca sebagai "kode app" dan framework ikut dimatikan.
     */
    private static int callerIndex(StackTraceElement[] st) {
        for (int i = 0; i < st.length; i++) {
            if (isHookFrame(st[i].getClassName())) continue;
            return i;
        }
        return st.length;
    }

    private static boolean isHookFrame(String cn) {
        return cn.contains("Xposed")
                || cn.contains("LSPHooker_")
                || cn.endsWith("$Hooker")
                || cn.equals("J")
                || cn.startsWith("de.robv.android.xposed")
                || cn.startsWith("id.kuyang.fuckaccessibility");
    }

    private static boolean appCaller() {
        try {
            StackTraceElement[] st = new Throwable().getStackTrace();
            int idx = callerIndex(st);
            if (idx >= st.length) return true;
            String cn = st[idx].getClassName();
            for (String p : FRAMEWORK_PREFIXES) {
                if (cn.startsWith(p)) return false;
            }
            return true;
        } catch (Throwable ignored) {
        }
        return true;
    }

    /** Beberapa frame pemanggil, biar kelihatan app memanggil dari mana. */
    private static String caller() {
        try {
            StackTraceElement[] st = new Throwable().getStackTrace();
            int idx = callerIndex(st);
            if (idx >= st.length) return "?";
            StringBuilder sb = new StringBuilder();
            for (int i = idx; i < st.length && i < idx + 6; i++) {
                if (i > idx) sb.append(" > ");
                sb.append(st[i].getClassName()).append('.').append(st[i].getMethodName());
            }
            return sb.toString();
        } catch (Throwable t) {
            return "?";
        }
    }

    private void hookList(String method, Class<?>... args) {
        XposedHelpers.findAndHookMethod(AccessibilityManager.class, method, with(args, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
                Object r = p.getResult();
                if (!(r instanceof List)) return;
                if (appCaller()) {
                    if (Config.DEBUG) log(method + " -> empty (app) real=" + ((List<?>) r).size());
                    p.setResult(Collections.emptyList());
                    return;
                }
                List<?> out = filter((List<?>) r);
                if (Config.DEBUG) log(method + " now " + out.size());
                p.setResult(out);
            }
        }));
    }

    /**
     * findAndHookMethod memakai Object...; kalau Class[] dioper langsung, dia dianggap satu
     * parameter bertipe Class[] (bukan di-spread). Jadi digabung manual di sini.
     */
    private static Object[] with(Class<?>[] types, Object last) {
        Object[] out = new Object[types.length + 1];
        System.arraycopy(types, 0, out, 0, types.length);
        out[types.length] = last;
        return out;
    }

    private static int getStringLogs;

    private void hookSettings() {
        // Some apps read the raw secure setting instead of asking AccessibilityManager.
        safe("secure.getString", () -> XposedHelpers.findAndHookMethod(Settings.Secure.class, "getString",
                ContentResolver.class, String.class, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        String key = (String) p.args[1];
                        boolean wanted = KEY_LIST.equals(key) || KEY_ENABLED.equals(key);
                        Object r = p.getResult();
                        if (!wanted || !(r instanceof String)) return;
                        boolean app = appCaller();
                        if (Config.DEBUG && getStringLogs++ < ISENABLED_LOG_LIMIT) {
                            log("getString(" + key + ") app=" + app + " real=" + r + " <- " + caller());
                        }
                        if (!app) {
                            if (KEY_LIST.equals(key)) p.setResult(filterCsv((String) r));
                            return;
                        }
                        p.setResult(KEY_ENABLED.equals(key) ? "0" : "");
                    }
                }));

        // getInt()/getLong() internal framework memakai jalur ini, jadi harus ikut caller-aware.
        safe("secure.getStringForUser",
                () -> XposedHelpers.findAndHookMethod(Settings.Secure.class, "getStringForUser",
                        ContentResolver.class, String.class, int.class, new XC_MethodHook() {
                            @Override
                            protected void afterHookedMethod(MethodHookParam p) {
                                String key = (String) p.args[1];
                                if (!KEY_LIST.equals(key) && !KEY_ENABLED.equals(key)) return;
                                Object r = p.getResult();
                                if (!(r instanceof String)) return;
                                boolean app = appCaller();
                                if (Config.DEBUG && getStringLogs++ < ISENABLED_LOG_LIMIT) {
                                    log("getStringForUser(" + key + ") app=" + app + " real=" + r + " <- " + caller());
                                }
                                if (!app) {
                                    if (KEY_LIST.equals(key)) p.setResult(filterCsv((String) r));
                                    return;
                                }
                                p.setResult(KEY_ENABLED.equals(key) ? "0" : "");
                            }
                        }));

        safe("secure.getInt/3", () -> hookEnabledInt(ContentResolver.class, String.class, int.class));
        safe("secure.getInt/2", () -> hookEnabledInt(ContentResolver.class, String.class));

        // Detector yang malas bisa query Settings.Secure langsung, melewati getString.
        safe("resolver.query", () -> hookSecureQuery());

        // Listener: varian 2-arg (Context) baru ada di API 31+, varian 1-arg ada di semua versi.
        safe("stateListener", () -> hookListener("AccessibilityStateChangeListener", null));
        safe("stateListener/1", () -> hookListener("AccessibilityStateChangeListener", Context.class));
        safe("touchListener", () -> hookListener("TouchExplorationStateChangeListener", null));
        safe("touchListener/1", () -> hookListener("TouchExplorationStateChangeListener", Context.class));
    }

    private void hookListener(String simpleName, Class<?> contextArg) {
        Class<?> listener;
        try {
            listener = XposedHelpers.findClass(
                    "android.view.accessibility.AccessibilityManager$" + simpleName, null);
        } catch (Throwable t) {
            return;
        }
        Class<?>[] types = contextArg == null
                ? new Class<?>[]{listener}
                : new Class<?>[]{contextArg, listener};
        String add = "add" + simpleName;
        String remove = "remove" + simpleName;
        XC_MethodHook cb = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
                if (Config.DEBUG) log(p.method.getName() + " ok");
            }
        };
        XposedHelpers.findAndHookMethod(AccessibilityManager.class, add, with(types, cb));
        XposedHelpers.findAndHookMethod(AccessibilityManager.class, remove, with(types, cb));
    }

    private void hookEnabledInt(Class<?>... args) {
        XposedHelpers.findAndHookMethod(Settings.Secure.class, "getInt", with(args, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
                if (!KEY_ENABLED.equals(p.args[1])) return;
                if (!appCaller()) return;
                if (Config.DEBUG) log("getInt(" + p.args[1] + ") -> 0 (app) real=" + p.getResult() + " <- " + caller());
                p.setResult(0);
            }
        }));
    }

    private static final String SECURE_URI = "content://settings/secure";

    private void hookSecureQuery() {
        XC_MethodHook cb = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
                Object uri = p.args[0];
                if (!(uri instanceof Uri) || !SECURE_URI.equals(uri.toString())) return;
                if (!appCaller()) return;
                Object r = p.getResult();
                if (r instanceof Cursor) p.setResult(blankA11y((Cursor) r));
            }
        };
        safe("query/5", () -> XposedHelpers.findAndHookMethod(ContentResolver.class, "query",
                with(new Class<?>[]{Uri.class, String[].class, String.class, String[].class, String.class}, cb)));
        safe("query/cancel", () -> XposedHelpers.findAndHookMethod(ContentResolver.class, "query",
                with(new Class<?>[]{Uri.class, String[].class, String.class, String[].class, String.class,
                        CancellationSignal.class}, cb)));
        safe("query/bundle", () -> XposedHelpers.findAndHookMethod(ContentResolver.class, "query",
                with(new Class<?>[]{Uri.class, String[].class, String.class, String[].class, String.class,
                        Bundle.class}, cb)));
        safe("query/cancelBundle", () -> XposedHelpers.findAndHookMethod(ContentResolver.class, "query",
                with(new Class<?>[]{Uri.class, String[].class, String.class, String[].class, String.class,
                        Bundle.class, CancellationSignal.class}, cb)));
    }

    /** Salin cursor apa adanya, tapi kosongkan nilai a11y supaya terbaca "mati". */
    private static Cursor blankA11y(Cursor c) {
        int name = c.getColumnIndex("name");
        int value = c.getColumnIndex("value");
        if (name < 0 || value < 0) return c;
        String[] cols = c.getColumnNames();
        MatrixCursor out = new MatrixCursor(cols, c.getCount());
        boolean done = false;
        try {
            while (c.moveToNext()) {
                Object[] row = new Object[cols.length];
                for (int i = 0; i < cols.length; i++) row[i] = c.getString(i);
                Object n = row[name];
                if (KEY_LIST.equals(n)) row[value] = "";
                else if (KEY_ENABLED.equals(n)) row[value] = "0";
                out.addRow(row);
            }
            done = true;
        } catch (Throwable ignored) {
        }
        if (!done) return c; // cursor asli belum habis/tertutup
        c.close();
        return out;
    }
}

package id.kuyang.fuckaccessibility;

import android.content.ContentResolver;
import android.content.Context;
import android.provider.Settings;
import android.view.accessibility.AccessibilityManager;

import java.util.ArrayList;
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

    private void hookManager() {
        // New + old API surface that returns service objects.
        safe("enabledList", () -> hookList("getEnabledAccessibilityServiceList", int.class));
        safe("installedList", () -> hookList("getInstalledAccessibilityServiceList"));
        safe("serviceList", () -> hookList("getAccessibilityServiceList", int.class));

        // Aggregate flags: only forced off when FORCE_OFF and nothing visible is left.
        safe("isEnabled", () -> XposedHelpers.findAndHookMethod(AccessibilityManager.class, "isEnabled",
                new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        if (!Boolean.TRUE.equals(p.getResult())) return;
                        int n = visibleEnabledCount(p.thisObject);
                        if (Config.DEBUG) log("isEnabled raw=" + p.getResult() + " visible=" + n + " <- " + caller());
                        if (Config.FORCE_OFF && n == 0) {
                            p.setResult(false);
                            if (Config.DEBUG) log("isEnabled forced false");
                        }
                    }
                }));

        safe("isTouchExplorationEnabled",
                () -> XposedHelpers.findAndHookMethod(AccessibilityManager.class,
                        "isTouchExplorationEnabled",
                        new XC_MethodHook() {
                            @Override
                            protected void afterHookedMethod(MethodHookParam p) {
                                if (!Boolean.TRUE.equals(p.getResult())) return;
                                int n = visibleEnabledCount(p.thisObject);
                                if (Config.DEBUG) log("isTouchExplorationEnabled raw=true visible=" + n + " <- " + caller());
                                if (Config.FORCE_OFF && n == 0) p.setResult(false);
                            }
                        }));
    }

    /** Beberapa frame pemanggil, biar kelihatan app memanggil dari mana. */
    private static String caller() {
        try {
            StackTraceElement[] st = new Throwable().getStackTrace();
            StringBuilder sb = new StringBuilder();
            for (int i = 2; i < st.length && i < 6; i++) {
                if (i > 2) sb.append(" > ");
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
                if (Config.DEBUG) log(method + " returned " + (r instanceof List ? ((List<?>) r).size() : "?"));
                if (!(r instanceof List)) return;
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

    private static int visibleEnabledCount(Object manager) {
        try {
            Object r = XposedHelpers.callMethod(manager, "getEnabledAccessibilityServiceList", 0);
            return r instanceof List ? ((List<?>) r).size() : 1;
        } catch (Throwable t) {
            return 1; // fail open: don't claim accessibility is off
        }
    }

    private void hookSettings() {
        // Some apps read the raw secure setting instead of asking AccessibilityManager.
        safe("secure.getString", () -> XposedHelpers.findAndHookMethod(Settings.Secure.class, "getString",
                ContentResolver.class, String.class, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        if (!KEY_LIST.equals(p.args[1])) return;
                        Object r = p.getResult();
                        if (r instanceof String) p.setResult(filterCsv((String) r));
                    }
                }));

        safe("secure.getStringForUser",
                () -> XposedHelpers.findAndHookMethod(Settings.Secure.class, "getStringForUser",
                        ContentResolver.class, String.class, int.class, new XC_MethodHook() {
                            @Override
                            protected void afterHookedMethod(MethodHookParam p) {
                                if (!KEY_LIST.equals(p.args[1])) return;
                                Object r = p.getResult();
                                if (r instanceof String) p.setResult(filterCsv((String) r));
                            }
                        }));

        safe("secure.getInt/3", () -> hookEnabledInt(ContentResolver.class, String.class, int.class));
        safe("secure.getInt/2", () -> hookEnabledInt(ContentResolver.class, String.class));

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
                if (Config.DEBUG) log("getInt(" + p.args[1] + ")=" + p.getResult() + " <- " + caller());
                if (!Config.FORCE_OFF) return;
                if (Integer.valueOf(1).equals(p.getResult())) {
                    Object csv = XposedHelpers.callStaticMethod(Settings.Secure.class,
                            "getString", p.args[0], KEY_LIST);
                    if (csv instanceof String && ((String) csv).isEmpty()) {
                        p.setResult(0);
                        if (Config.DEBUG) log("getInt forced 0");
                    }
                }
            }
        }));
    }
}

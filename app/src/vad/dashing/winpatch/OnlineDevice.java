package vad.dashing.winpatch;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import java.io.File;
import java.io.FileInputStream;
import java.lang.reflect.Method;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;
import vad.dashing.winpatch.device.RootShell;

/**
 * What the head unit tells the update server about itself: the last 4 characters of the VIN (the rest never leaves
 * the head unit), firmware and the installed app.
 */
final class OnlineDevice {
    static final String VIN_PROP = "persist.adayo.vinConfig";
    // the system files read here (fields, so the checks on a desktop JVM can point them elsewhere)
    static String launcherApk = "/system/app/Launcher/Launcher.apk";
    static String systemUiApk = "/system/priv-app/AtcSystemUI/AtcSystemUI.apk";
    static String settingsApk = "/system/app/AdayoSettingsService/AdayoSettingsService.apk";

    /**
     * For the logs: the downloaded builds, the background job as the system sees it, the network (no names, no
     * addresses) and how much this app and the whole head unit downloaded.
     */
    static final String ONLINE_LOG = "date; for d in /data/user_de/0/vad.dashing.winpatch/files/online "
            + "/data/data/vad.dashing.winpatch/files/online; do ls -la $d 2>/dev/null; done; echo; echo ==== job; "
            + "dumpsys jobscheduler vad.dashing.winpatch 2>/dev/null | head -n 150; echo; echo ==== wifi; "
            + "dumpsys wifi 2>/dev/null | grep -m 5 -i \"mWifiInfo\" | grep -o -i -E \"(rssi|link speed|frequency|score): *[-0-9]+[a-z]*\"; "
            + "echo; echo ==== network; dumpsys connectivity 2>/dev/null | grep -o -E \"type: [A-Z_]+\\[[^]]*\\], state: [A-Z_]+/[A-Z_]+\" "
            + "| head -n 10; echo; cat /proc/net/dev; echo; U=$(stat -c %u /data/user_de/0/vad.dashing.winpatch 2>/dev/null); "
            + "echo \"uid $U\"; grep \" $U \" /proc/net/xt_qtaguid/stats 2>/dev/null";

    private OnlineDevice() {
    }

    static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (byte x : b) {
            sb.append(Character.forDigit((x >> 4) & 15, 16)).append(Character.forDigit(x & 15, 16));
        }
        return sb.toString();
    }

    static String digest(String alg, File f) throws Exception {
        MessageDigest d = MessageDigest.getInstance(alg);
        FileInputStream in = new FileInputStream(f);
        try {
            byte[] buf = new byte[256 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                d.update(buf, 0, n);
            }
        } finally {
            in.close();
        }
        return hex(d.digest());
    }

    /** md5 or sha256 of a file, remembered by size and time so the large files are read once. */
    static String cached(SharedPreferences prefs, String alg, File f) {
        try {
            if (!f.isFile()) {
                return "";
            }
            String stamp = alg + ":" + f.length() + ":" + f.lastModified();
            String key = "sum_" + alg + "_" + f.getAbsolutePath();
            String old = prefs.getString(key, "");
            int sep = old.lastIndexOf('|');
            if (sep > 0 && old.substring(0, sep).equals(stamp)) {
                return old.substring(sep + 1);
            }
            String sum = digest(alg, f);
            prefs.edit().putString(key, stamp + "|" + sum).apply();
            return sum;
        } catch (Throwable t) {
            return "";
        }
    }

    /** md5 of the stock file: a file patched by this app stands for the stock file it was made from. */
    static String stockOf(String current, String stock, String patched, String[] old) {
        if (current.equals(patched)) {
            return stock;
        }
        for (String o : old) {
            if (current.equals(o)) {
                return stock;
            }
        }
        return current;
    }

    static boolean ours(String current, String patched, String[] old) {
        return !current.equals(stockOf(current, "", patched, old));
    }

    static String launcherMd5(SharedPreferences prefs) {
        return cached(prefs, "MD5", new File(launcherApk));
    }

    static String systemUiMd5(SharedPreferences prefs) {
        return cached(prefs, "MD5", new File(systemUiApk));
    }

    static Map<String, Object> firmware(SharedPreferences prefs) {
        String l = launcherMd5(prefs);
        String s = systemUiMd5(prefs);
        Map<String, Object> fw = new LinkedHashMap<String, Object>();
        fw.put("incremental", Build.VERSION.INCREMENTAL);
        fw.put("display", Build.DISPLAY);
        fw.put("fingerprint", Build.FINGERPRINT);
        fw.put("launcher_md5", OnlineFw.launcherStock(l));
        fw.put("systemui_md5", OnlineFw.systemUiStock(s));
        return fw;
    }

    static String appSha(Context ctx, SharedPreferences prefs) {
        try {
            return cached(prefs, "SHA-256", new File(ctx.getPackageCodePath()));
        } catch (Throwable t) {
            return "";
        }
    }

    static String normalizeVin(String v) {
        if (v == null) {
            return "";
        }
        StringBuilder b = new StringBuilder();
        for (char c : v.trim().toUpperCase(java.util.Locale.ROOT).toCharArray()) {
            if ((c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')) {
                b.append(c);
            }
        }
        String s = b.toString();
        if (s.length() < 11 || "NULL".equals(s)) {
            return "";
        }
        return s.length() > 32 ? s.substring(0, 32) : s;
    }

    static String sysprop(String key) {
        try {
            Class<?> c = Class.forName("android.os.SystemProperties");
            Method m = c.getMethod("get", String.class);
            Object v = m.invoke(null, key);
            return v instanceof String ? (String) v : "";
        } catch (Throwable t) {
            return "";
        }
    }

    /** The firmware service of Adayo (where it is on the boot classpath). */
    static String vendorVin() {
        try {
            Class<?> c = Class.forName("com.adayo.proxy.system.systemservice.SystemServiceManager");
            Object mgr = c.getMethod("getInstance").invoke(null);
            for (int i = 0; i < 5 && mgr != null; i++) {
                Object ok = c.getMethod("conectsystemService").invoke(mgr);
                if (Boolean.TRUE.equals(ok)) {
                    Object v = c.getMethod("getSystemConfigInfo", byte.class).invoke(mgr, (byte) 16);
                    return v instanceof String ? (String) v : "";
                }
                Thread.sleep(500);
            }
        } catch (Throwable ignored) {
            // not on this firmware
        }
        return "";
    }

    /** What the server gets instead of the VIN: its last 4 characters ("" when the VIN is not read). */
    static String vinTail(String vin) {
        return vin == null || vin.length() < 11 ? "" : vin.substring(vin.length() - 4);
    }

    /** The VIN with all but the last 4 characters hidden: ************0427. */
    static String vinMasked(String vin) {
        String tail = vinTail(vin);
        if (tail.isEmpty()) {
            return "";
        }
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < vin.length() - 4; i++) {
            b.append('*');
        }
        return b.append(tail).toString();
    }

    /** Text that leaves the head unit (properties, logs): every copy of the VIN replaced by its masked form. */
    static String hideVin(String text, String vin) {
        if (text == null || vinTail(vin).isEmpty()) {
            return text;
        }
        String m = vinMasked(vin);
        return text.replace(vin, m).replace(vin.toLowerCase(java.util.Locale.ROOT), m);
    }

    static String vin(RootShell shell) {
        String v = normalizeVin(sysprop(VIN_PROP));
        if (v.isEmpty() && shell != null) {
            try {
                v = normalizeVin(shell.rootText("getprop " + VIN_PROP));
            } catch (Throwable ignored) {
                // next way
            }
        }
        if (v.isEmpty()) {
            v = normalizeVin(vendorVin());
        }
        return v;
    }
}

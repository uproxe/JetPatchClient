package vad.dashing.winpatch;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import vad.dashing.winpatch.device.RootShell;

/**
 * The installer's side of the online part: it knows no patches. It sends the system files as they are (and the
 * stock copies an earlier JetPatch kept, if any), the files for the car colour and the dashcam ({@link CarFiles}),
 * a short set of logs, and is replaced by the build sent to it.
 */
final class OnlineFw {
    static final String VERSION = "2.1.7";
    /** How the installer is named in the admin panel (the full app reports its bare version). */
    static final String NAME = VERSION + " установщик";
    /**
     * Not raised with the version: a build put in through the system's own installer («Установить вручную») must have
     * at least this code, and the builds in use start at 209. The same code installs over the installers before it.
     */
    static final int CODE = 208;
    /** What to do by hand when an update does not go in. */
    static final String HAND_HINT = " Или нажмите «Установить вручную».";
    static final String LAUNCHER_BACKUP = "/data/local/tmp/winpatch/backup/Launcher.stock.apk";
    static final String SYSTEMUI_BACKUP = "/data/local/tmp/winpatch/backup/AtcSystemUI.stock.apk";

    private OnlineFw() {
    }

    /** The installer takes every build it is given: whatever version it has, it holds no patches. */
    static boolean older(String version) {
        return false;
    }

    static String launcherStock(String current) {
        return current;
    }

    static String systemUiStock(String current) {
        return current;
    }

    static boolean launcherFromBackup(RootShell shell, String current) {
        return false;
    }

    static boolean systemUiFromBackup(RootShell shell, String current) {
        return false;
    }

    static String launcherStockMd5() {
        return "";
    }

    static String systemUiStockMd5() {
        return "";
    }

    static final String W = "/data/local/tmp/winpatch";
    /** CarPlay, its window and Android Auto: a build keeps the stock copies that match them, for rollback. */
    static String carPlayApk = "/system/app/CarPlay/CarPlay.apk";
    static String carPlayViewApk = "/system/app/CarPlayView/CarPlayView.apk";
    static String androidAutoApk = "/system/app/AndroidAuto/AndroidAuto.apk";
    static String carPlayConfig = "/system/etc/adayo/carplay/CarPlayManagerConfig.json";

    /**
     * Everything else a build for a new firmware is made and checked against, sent next to the launcher and
     * SystemUI: stock copies an earlier JetPatch kept, the originals of CarPlay and
     * Android Auto from before they were patched, those files as they are now, the CarPlay screen settings and a short description of the head
     * unit (properties and md5 of all of these).
     */
    static List<OnlineFiles.Source> extraSources(RootShell shell, File dir) {
        List<OnlineFiles.Source> out = new ArrayList<OnlineFiles.Source>();
        String[][] kept = {
                {"launcher-backup", LAUNCHER_BACKUP, "Launcher.apk"},
                {"systemui-backup", SYSTEMUI_BACKUP, "AtcSystemUI.apk"},
                {"androidauto-orig", W + "/AndroidAuto.orig.apk", "AndroidAuto.apk"},
                {"carplay-orig", W + "/CarPlay.orig.apk", "CarPlay.apk"},
                {"carplayview-orig", W + "/CarPlayView.orig.apk", "CarPlayView.apk"},
                {"carplay-config-stock", W + "/CarPlayManagerConfig.stock.json", "CarPlayManagerConfig.json"},
        };
        for (String[] k : kept) {
            add(out, rootCopy(shell, dir, k[0], k[1], k[2]));
        }
        String[][] system = {
                {"carplay", carPlayApk}, {"carplayview", carPlayViewApk}, {"androidauto", androidAutoApk},
                {"carplay-config", carPlayConfig},
        };
        StringBuilder md5s = new StringBuilder();
        for (String[] f : system) {
            File file = new File(f[1]);
            OnlineFiles.Source src = null;
            try {
                src = file.isFile() && file.canRead() ? new OnlineFiles.Source(f[0], file, OnlineDevice.digest("MD5", file))
                        : rootCopy(shell, dir, f[0], f[1], file.getName());
            } catch (Throwable ignored) {
                // without it
            }
            add(out, src);
            md5s.append(' ').append(f[1]);
        }
        add(out, info(shell, dir, md5s.toString()));
        return out;
    }

    private static void add(List<OnlineFiles.Source> out, OnlineFiles.Source s) {
        if (s != null) {
            out.add(s);
        }
    }

    /** A file only root can read, copied where the app can read it; null when there is none. */
    static OnlineFiles.Source rootCopy(RootShell shell, File dir, String label, String path, String name) {
        try {
            String has = shell.rootText("[ -f " + path + " ] && echo yes");
            if (has == null || !has.trim().equals("yes")) {
                return null;
            }
            File sub = new File(dir, label);
            sub.mkdirs();
            File copy = new File(sub, name);
            String rp = OnlineFiles.rootPath(copy);
            shell.rootText("cat " + path + " > " + rp + " && chmod 666 " + rp);
            String want = String.valueOf(shell.rootText("md5sum " + path + " 2>/dev/null")).trim();
            String md5 = copy.isFile() ? OnlineDevice.digest("MD5", copy) : "";
            if (copy.length() > 0 && want.startsWith(md5 + " ")) {
                return new OnlineFiles.Source(label, copy, md5);
            }
            copy.delete(); // half a file (no space left) would look like a whole one on the server
            OnlineFiles.skipped.add(path + " (" + want + ")");
        } catch (Throwable t) {
            OnlineFiles.skipped.add(path + ": " + OnlineFiles.msg(t));
        }
        return null;
    }

    /** Firmware properties and md5 of the files a build depends on, as root sees them; the VIN in them is hidden. */
    static OnlineFiles.Source info(RootShell shell, File dir, String systemFiles) {
        try {
            String vin = OnlineDevice.vin(shell);
            String text = shell.rootText("getprop 2>&1; echo; md5sum " + OnlineDevice.launcherApk + " " + OnlineDevice.systemUiApk
                    + " " + OnlineDevice.settingsApk + systemFiles + " " + W + "/*.apk " + W + "/*.json " + W + "/backup/* 2>&1; echo; ls -la "
                    + W + " " + W + "/backup 2>&1");
            File sub = new File(dir, "info");
            sub.mkdirs();
            File f = new File(sub, "info.txt");
            FileOutputStream o = new FileOutputStream(f);
            try {
                o.write((text == null ? "" : OnlineDevice.hideVin(text, vin)).getBytes("UTF-8"));
            } finally {
                o.close();
            }
            return new OnlineFiles.Source("info", f, OnlineDevice.digest("MD5", f));
        } catch (Throwable ignored) {
            return null;
        }
    }

    static final String[][] LOGS = {
            {"device_props.txt", "getprop"},
            {"device_system.txt", "uname -a; uptime; cat /proc/meminfo | head -5; df -h /data /system"},
            {"packages.txt", "pm list packages -f -U"},
            {"app.txt", "dumpsys package vad.dashing.winpatch | head -80; ls -la /data/local/tmp/winpatch"},
            {"settings.txt", "settings list global | grep -i -E \"^tbox_|adayo_skin|adb_enabled\""},
            {"system_files.txt", "md5sum /system/app/Launcher/Launcher.apk /system/priv-app/AtcSystemUI/AtcSystemUI.apk "
                    + "/system/app/CarPlay/CarPlay.apk /system/app/CarPlayView/CarPlayView.apk /system/app/AndroidAuto/AndroidAuto.apk"},
            {"install.txt", "cat " + W + "/update.log; echo; echo earlier:; cat " + W + "/update.history; echo; cat " + W + "/update.job; echo; ls -la " + W + " " + W + "/backup; "
                    + "df -h /data /data/local/tmp; ps -A 2>/dev/null | grep -i -E \"pm|install|dex2oat\"; "
                    + "for c in setsid nohup md5sum sha256sum; do printf \"%s: \" $c; command -v $c || echo нет; done"},
            {"online_state.txt", OnlineDevice.ONLINE_LOG},
            {"logcat.txt", "logcat -d -v threadtime -b main -b system -b crash -t 20000"},
    };

    /** The installer's logs as one zip (the VIN hidden), for the server or for a folder the user picked. */
    static void collect(SharedPreferences p, RootShell shell, String name, java.io.OutputStream os, String what) throws Exception {
        String vin = OnlineDevice.vin(shell);
        String before = p.getString("progress", ""); // what the app was doing: the collecting overwrites it
        ZipOutputStream zip = new ZipOutputStream(os);
        try {
            for (int i = 0; i < LOGS.length && !OnlineJob.stop; i++) {
                p.edit().putString(what, "Собираю логи: " + (i + 1) + " из " + LOGS.length).apply();
                String out;
                try {
                    out = shell != null ? shell.rootText(LOGS[i][1] + " 2>&1") : local(LOGS[i][1] + " 2>&1");
                } catch (Throwable t) {
                    out = "ошибка: " + t;
                }
                zip.putNextEntry(new ZipEntry(name + "/" + LOGS[i][0]));
                zip.write(OnlineDevice.hideVin(out == null ? "" : out, vin).getBytes("UTF-8"));
                zip.closeEntry();
            }
            StringBuilder state = new StringBuilder("JetPatch " + VERSION + " (установщик)\n");
            for (String k : new String[] {"requested", "id", "state", "text", "error", "fails", "last_ok",
                    "download", "loading", "cancelled", "inst_build", "inst_tries", "inst_at", "inst_said", "adb_said", "logs_root", "hand",
                    "send_fails", "fw_done", "car_done", "car_zip"}) {
                state.append(k).append(" = ").append(p.getString(k, "")).append('\n');
            }
            state.append("progress = ").append(before).append("\n\nжурнал:\n").append(p.getString("diary", ""));
            zip.putNextEntry(new ZipEntry(name + "/00_summary.txt"));
            zip.write(state.toString().getBytes("UTF-8"));
            zip.closeEntry();
        } finally {
            zip.finish();
        }
    }

    /** Without root: what the app itself may run and read. */
    static String local(String cmd) throws Exception {
        Process pr = new ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start();
        pr.getOutputStream().close();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        InputStream in = pr.getInputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0 && out.size() < 8 << 20) {
            out.write(buf, 0, n);
        }
        pr.destroy();
        return out.toString("UTF-8");
    }

    static String logName() {
        return "log_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(new Date());
    }

    static void sendLogs(Context ctx, SharedPreferences p, Net net) {
        RootShell shell = null;
        File zipFile = null;
        try {
            try {
                shell = OnlineSync.shell(ctx);
                p.edit().putString("logs_root", "есть").apply();
            } catch (Throwable t) {
                p.edit().putString("logs_root", "нет: " + OnlineFiles.msg(t)).apply();
            }
            String name = logName();
            File dir = new File(ctx.getFilesDir(), "online");
            dir.mkdirs();
            zipFile = new File(dir, "JetPatch_" + name + ".zip");
            FileOutputStream o = new FileOutputStream(zipFile);
            try {
                collect(p, shell, name, o, "progress");
            } finally {
                o.close();
            }
            OnlineSync.close(shell);
            shell = null;
            p.edit().putString("progress", "Отправляю логи: " + Online.mb(zipFile.length()) + " МБ").apply();
            OnlineSync.sendLogZip(net, zipFile);
            p.edit().putString("progress", "").apply();
        } catch (Throwable t) {
            Online.note(p, "Логи не отправлены: " + t);
            if (!OnlineJob.stop) { // stopped by the system: the next round sends them, nothing is wrong
                p.edit().putString("progress", "").putString("error", "Логи не отправлены: " + OnlineFiles.msg(t)).apply();
            }
        } finally {
            OnlineSync.close(shell);
            if (zipFile != null) {
                zipFile.delete();
            }
        }
    }

    static void afterUpdate(Context ctx, SharedPreferences p, Net net, String appSha) {
        // nothing to put in: the full build does that after it replaces this app
    }

    static void replaced(Context ctx) {
    }

    static void settled() {
    }

    static void watch(Context ctx) {
    }
}

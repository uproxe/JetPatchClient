package vad.dashing.winpatch;

import android.content.SharedPreferences;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import vad.dashing.winpatch.device.RootShell;

/**
 * The files the car colour (launcher, car settings, 360 cameras) and the dashcam are made from: they differ between
 * firmwares and are not part of the firmware files for a build. One zip with the files under their paths, files.txt
 * (md5, size, path and what became of it) and state.txt (camera services, properties, folders). Files we have already
 * are only listed.
 */
final class CarFiles {
    static final String LABEL = "car";
    static final String ZIP = "car-files.zip";
    static String KEPT = "/data/local/tmp/winpatch/backup/";

    /** What to take: a path (or pattern) and the stock copy JetPatch keeps of it when it is patched. */
    static String[][] files = {
            // the colour of the car in the car settings and in the themes
            {"/system/app/CarSetting/CarSetting.apk", KEPT + "CarSetting.stock.apk"},
            {"/system/app/theme*/theme*.apk", ""},
            // the 360 cameras: the app and the model of the car
            {"/system/app/AdayoAVM/AdayoAVM.apk", KEPT + "AdayoAVM.stock.apk"},
            {"/vendor/avm/Q7.bin", KEPT + "Q7.stock.bin"},
            {"/vendor/avm/Q8.bin", KEPT + "Q8.stock.bin"},
            {"/vendor/avm/*", ""},
            // the camera service the dashcam records with
            {"/system/bin/atcavm_server", ""},
            {"/system/lib64/libatcavm_jni.so", ""},
            {"/system/lib64/libgui.so", ""},
            {"/system/framework/boot-autochips.vdex", ""},
            {"/vendor/lib64/libavm*.so", ""},
            {"/vendor/lib64/libcamera.source.so", ""},
            {"/vendor/bin/hw/vendor.autochips.hardware.avmhal*", ""},
            {"/vendor/etc/atc_camera_config.xml", ""},
    };
    /** The launcher, when the firmware files are not sent along: the colour of the car on the home screen. */
    static String[] launcher = {"/system/app/Launcher/Launcher.apk", KEPT + "Launcher.stock.apk"};

    /** md5 of files that need not be sent: those of firmware V00.05.09 and the launcher of 1745043986 and 1760496596. */
    static Set<String> known = new HashSet<String>(Arrays.asList(
            "06dbb6dbff6f47835e33bcd1591dbdf4", "8996a948e99cc2f3bce20a6dbf674e5a", "a532d85f19a7baf8eb017b1917328e07",
            "43781ecded95f6a4ec829aef9ce5fa3a", "8a619b80433f34418b92ff53820b1c78", "974d66798e979d34583bac393204a347",
            "006c1fa5e6a34e3988025df48b732fdd", "2336da266e6132e97b2bddc6d1ab68a8", "703b14314b498ca1cd1296cefac96d22",
            "41aaf629248f16fb62d942aca2020d51", "66ee368645ee5bf08675cebb8e511264", "d4101ee6b3cb5a1910d5f82cdd0df874",
            "3f1975024edf4acf158a0d8cbcf908f8", "eb01fc1ccaf52ae17262db8e74d0318a", "5859f2ba73bd52bfd9493a9a5fde48ec",
            "3c5934f9b457a861aec8ed3dc33567cd", "0640ad64f544274670964092626c3cbb", "90d6ec94b24b81c237f88d7243a0452e",
            "9f41655cd0ddf5003d3680bf7d42c8ea", "77b03b865be752ebe7d1729af1aba558", "e501b701f19de9e59e97eb74c11d598f",
            "aa0ab244b6427a91553c589105bb12fa", "54186856ac823470788c790e22fd4fc1", "6d80cc4f32d979d02b49cfe62c17d1cb"));

    /** Free space the copies need at most. */
    static long room = 150L * 1024 * 1024;

    private static final String STATE = "getprop 2>/dev/null | grep -i -E \"avm|camera|incremental|build.display|board|adayo\"; "
            + "echo; echo ==== services; service list 2>/dev/null | grep -i -E \"avm|camera|autochips\"; "
            + "echo; echo ==== processes; ps -A 2>/dev/null | grep -i -E \"avm|camera|autochips\"; "
            + "echo; echo ==== folders; ls -laZ /vendor/avm /system/app/AdayoAVM /system/app/CarSetting /data/local/tmp/winpatch/backup 2>&1; "
            + "echo; echo ==== mounts; mount | grep -E \" /(system|vendor|)( |$)\"; true";

    private CarFiles() {
    }

    private static final class Item {
        final String path;
        final String md5;

        Item(String path, String md5) {
            this.path = path;
            this.md5 = md5;
        }
    }

    /** Everything on this head unit that the patterns name, in the order of md5sum, each path once. */
    private static List<Item> look(RootShell shell, boolean withLauncher) throws Exception {
        StringBuilder all = new StringBuilder("md5sum");
        for (String[] f : files) {
            all.append(' ').append(f[0]);
            if (!f[1].isEmpty()) {
                all.append(' ').append(f[1]);
            }
        }
        if (withLauncher) {
            all.append(' ').append(launcher[0]).append(' ').append(launcher[1]);
        }
        String text = shell.rootText(all + " 2>/dev/null; true");
        List<Item> out = new ArrayList<Item>();
        Set<String> seen = new HashSet<String>();
        for (String line : (text == null ? "" : text).split("\n")) {
            String t = line.trim();
            int at = t.indexOf(' ');
            if (at != 32 || !t.substring(0, 32).matches("[0-9a-f]{32}")) {
                continue;
            }
            String path = t.substring(33).trim();
            if (path.startsWith("/") && seen.add(path)) {
                out.add(new Item(path, t.substring(0, 32)));
            }
        }
        return out;
    }

    /** The stock copy kept of this file, "" for none. */
    private static String keptCopy(String path) {
        for (String[] f : files) {
            if (f[0].equals(path)) {
                return f[1];
            }
        }
        return launcher[0].equals(path) ? launcher[1] : "";
    }

    /**
     * The zip, made once: a broken connection goes on with the same file. {@code withLauncher}: also the launcher,
     * when it is not among the firmware files sent at the same time.
     */
    static OnlineFiles.Source source(SharedPreferences p, RootShell shell, File dir, boolean withLauncher) throws Exception {
        File sub = new File(dir, LABEL);
        if (!sub.isDirectory() && !sub.mkdirs()) {
            throw new IllegalStateException("нет папки приложения");
        }
        File zip = new File(sub, ZIP);
        String made = android.os.Build.VERSION.INCREMENTAL + ":" + withLauncher + ":";
        if (zip.isFile()) {
            String md5 = OnlineDevice.digest("MD5", zip);
            if ((made + md5).equals(p.getString("car_zip", ""))) {
                return new OnlineFiles.Source(LABEL, zip, md5);
            }
            zip.delete();
        }
        long free = sub.getUsableSpace();
        if (free > 0 && free < room) {
            throw new IllegalStateException("на ГУ мало места: свободно " + Online.mb(free) + " МБ, нужно " + Online.mb(room));
        }
        List<Item> items = look(shell, withLauncher);
        if (items.isEmpty()) {
            throw new IllegalStateException("магнитола не отдала список файлов");
        }
        Map<String, String> md5s = new LinkedHashMap<String, String>();
        for (Item i : items) {
            md5s.put(i.path, i.md5);
        }
        StringBuilder list = new StringBuilder("# md5, байт, файл, что с ним\n");
        Map<String, String> packed = new LinkedHashMap<String, String>(); // md5 -> path
        int unread = 0;
        File part = new File(sub, ZIP + ".part");
        ZipOutputStream z = new ZipOutputStream(new FileOutputStream(part));
        try {
            for (Item i : items) {
                if (OnlineJob.stop) {
                    throw new IllegalStateException("прервано");
                }
                p.edit().putString("progress", "Готовлю файлы для цвета авто и регистратора: " + (packed.size() + 1)).apply();
                String kept = md5s.get(keptCopy(i.path));
                String what;
                long size = new File(i.path).length();
                if (known.contains(i.md5)) {
                    what = "уже известен";
                } else if (kept != null && !kept.equals(i.md5)) {
                    what = "изменён, вместо него штатная копия";
                } else if (packed.containsKey(i.md5)) {
                    what = "то же, что " + packed.get(i.md5);
                } else {
                    size = pack(shell, sub, z, i);
                    if (size >= 0) {
                        packed.put(i.md5, i.path);
                        what = "в архиве";
                    } else {
                        unread++;
                        what = "не прочитан";
                    }
                }
                list.append(i.md5).append('\t').append(size > 0 ? String.valueOf(size) : "?").append('\t').append(i.path)
                        .append('\t').append(what).append('\n');
            }
            if (packed.isEmpty() && unread > 0) {
                throw new IllegalStateException("файлы на магнитоле не читаются");
            }
            String state = shell.rootText(STATE);
            text(z, "state.txt", state == null ? "" : OnlineDevice.hideVin(state, OnlineDevice.vin(shell)));
            text(z, "files.txt", list.toString());
        } finally {
            z.close();
        }
        if (!part.renameTo(zip)) {
            throw new IllegalStateException("нет места");
        }
        String md5 = OnlineDevice.digest("MD5", zip);
        p.edit().putString("car_zip", made + md5).apply();
        Online.note(p, "Файлы для цвета авто и регистратора: найдено " + items.size() + ", в архиве " + packed.size()
                + (unread > 0 ? ", не прочитано " + unread : "") + ", " + zip.length() + " байт");
        return new OnlineFiles.Source(LABEL, zip, md5);
    }

    /** Puts a file into the zip, read directly or as a copy made by root; its size, or -1 when it cannot be read. */
    private static long pack(RootShell shell, File sub, ZipOutputStream z, Item i) throws Exception {
        File src = new File(i.path);
        File copy = null;
        try {
            if (!src.canRead() || !i.md5.equals(md5(src))) {
                copy = new File(sub, "copy.tmp");
                String rp = OnlineFiles.rootPath(copy);
                shell.rootText("cat " + i.path + " > " + rp + " && chmod 666 " + rp);
                if (!copy.isFile() || !i.md5.equals(md5(copy))) {
                    return -1;
                }
                src = copy;
            }
            String name = i.path.startsWith(KEPT) ? "stock/" + i.path.substring(KEPT.length()) : i.path.substring(1);
            z.putNextEntry(new ZipEntry(name));
            InputStream in = new FileInputStream(src);
            long size = 0;
            try {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    z.write(buf, 0, n);
                    size += n;
                }
            } finally {
                in.close();
            }
            z.closeEntry();
            return size;
        } finally {
            if (copy != null) {
                copy.delete();
            }
        }
    }

    private static String md5(File f) {
        try {
            return OnlineDevice.digest("MD5", f);
        } catch (Throwable t) {
            return "";
        }
    }

    private static void text(ZipOutputStream z, String name, String text) throws Exception {
        z.putNextEntry(new ZipEntry(name));
        z.write(text.getBytes("UTF-8"));
        z.closeEntry();
    }
}

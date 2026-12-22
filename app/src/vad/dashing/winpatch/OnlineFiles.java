package vad.dashing.winpatch;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import vad.dashing.winpatch.device.RootShell;

/**
 * Sends the stock launcher, SystemUI and settings service of this firmware to the update server, for a build made
 * for it. Large files go in 16 MB pieces; pieces already on the server are not sent again after a broken connection.
 * index.txt says which pieces make which file.
 */
final class OnlineFiles {
    static final long PIECE = 16L * 1024 * 1024;

    static final class Source {
        final String label;
        final File file;
        final String md5;

        Source(String label, File file, String md5) {
            this.label = label;
            this.file = file;
            this.md5 = md5;
        }
    }

    static final class Piece {
        final String name;
        final File file;
        final long offset;
        final long length;
        String md5 = "";

        Piece(String name, File file, long offset, long length) {
            this.name = name;
            this.file = file;
            this.offset = offset;
            this.length = length;
        }
    }

    private OnlineFiles() {
    }

    /** Folder of the app on internal storage and the same folder as root sees it. */
    static File exchangeDir(Context ctx) {
        File d = ctx.getExternalFilesDir(null);
        return d == null ? null : new File(d, "online");
    }

    static String rootPath(File f) {
        String p = f.getAbsolutePath();
        return p.startsWith("/storage/emulated/0/") ? "/data/media/0/" + p.substring(20) : p;
    }

    /**
     * The stock file to send: the system file itself, or the stock copy kept in the backup (when the file on the
     * head unit is a patched one), copied where the app can read it. {@code stock}: md5 the copy must have, "" for
     * any.
     */
    static Source source(RootShell shell, File dir, String label, String target, String backup, boolean useBackup,
                         String stock, String current) throws Exception {
        if (!useBackup) {
            return new Source(label, new File(target), current);
        }
        File copy = new File(dir, new File(target).getName());
        shell.rootText("cat " + backup + " > " + rootPath(copy) + " && chmod 666 " + rootPath(copy));
        String m = copy.isFile() ? OnlineDevice.digest("MD5", copy) : "";
        if (m.isEmpty() || (!stock.isEmpty() && !stock.equals(m))) {
            throw new IllegalStateException("нет проверенной копии штатного файла " + new File(target).getName());
        }
        return new Source(label, copy, m);
    }

    static List<Piece> cut(List<Source> sources) {
        List<Piece> out = new ArrayList<Piece>();
        for (Source s : sources) {
            long len = s.file.length();
            int c = 0;
            for (long off = 0; off < len; off += PIECE) {
                String name = s.label + "__" + s.file.getName() + String.format(Locale.ROOT, ".c%02d", c++);
                out.add(new Piece(name, s.file, off, Math.min(PIECE, len - off)));
            }
        }
        return out;
    }

    static String pieceMd5(Piece pc) throws Exception {
        MessageDigest d = MessageDigest.getInstance("MD5");
        RandomAccessFile in = new RandomAccessFile(pc.file, "r");
        try {
            in.seek(pc.offset);
            byte[] buf = new byte[256 * 1024];
            long left = pc.length;
            while (left > 0) {
                int n = in.read(buf, 0, (int) Math.min(buf.length, left));
                if (n <= 0) {
                    throw new IllegalStateException("файл изменился");
                }
                d.update(buf, 0, n);
                left -= n;
            }
        } finally {
            in.close();
        }
        return OnlineDevice.hex(d.digest());
    }

    /** True when the server got everything. */
    static boolean send(Context ctx, final SharedPreferences p, Net net) {
        File dir = exchangeDir(ctx);
        RootShell shell = null;
        try {
            if (dir == null || (!dir.isDirectory() && !dir.mkdirs())) {
                throw new IllegalStateException("нет папки приложения");
            }
            shell = OnlineSync.shell(ctx);
            String l = OnlineDevice.launcherMd5(p);
            String s = OnlineDevice.systemUiMd5(p);
            List<Source> sources = new ArrayList<Source>();
            sources.add(source(shell, dir, "launcher", OnlineDevice.launcherApk, OnlineFw.LAUNCHER_BACKUP,
                    OnlineFw.launcherFromBackup(shell, l), OnlineFw.launcherStockMd5(), l));
            sources.add(source(shell, dir, "systemui", OnlineDevice.systemUiApk, OnlineFw.SYSTEMUI_BACKUP,
                    OnlineFw.systemUiFromBackup(shell, s), OnlineFw.systemUiStockMd5(), s));
            sources.addAll(OnlineFw.extraSources(shell, dir));
            File settings = new File(OnlineDevice.settingsApk);
            if (settings.isFile()) {
                sources.add(new Source("settings", settings, OnlineDevice.cached(p, "MD5", settings)));
            }
            List<Piece> pieces = cut(sources);
            long total = 0;
            StringBuilder index = new StringBuilder();
            index.append("# JetPatch: stock files of ").append(Build.DISPLAY).append('\n');
            index.append("# glue: cat the pieces of a file in order\n");
            for (Source src : sources) {
                index.append(src.label).append('\t').append(src.file.getName()).append('\t').append(src.file.length())
                        .append('\t').append(src.md5).append('\n');
                total += src.file.length();
            }
            File idx = new File(dir, "index.txt");
            FileOutputStream o = new FileOutputStream(idx);
            o.write(index.toString().getBytes("UTF-8"));
            o.close();
            Piece ip = new Piece("index.txt", idx, 0, idx.length());
            pieces.add(ip);
            // pieces the server already confirmed (name:md5), from an earlier broken attempt
            String sent = p.getString("fw_sent", "");
            long done = 0;
            List<Map<String, Object>> list = new ArrayList<Map<String, Object>>();
            for (Piece pc : pieces) {
                if (OnlineJob.stop) {
                    return false;
                }
                pc.md5 = pieceMd5(pc);
                String mark = pc.name + ":" + pc.md5;
                if (!sent.contains("\n" + mark + "\n")) {
                    final long base = done;
                    final long all = total;
                    Map<String, Object> r = net.put("/api/v1/upload/fw/" + pc.name, pc.file, pc.offset, pc.length, new Net.Progress() {
                        @Override
                        public boolean at(long d, long t) {
                            p.edit().putString("progress", "Отправляю файлы прошивки: " + Online.mb(Math.min(all, base + d))
                                    + " из " + Online.mb(all) + " МБ").apply();
                            return !OnlineJob.stop;
                        }
                    });
                    if (!pc.md5.equals(Json.str(r, "md5"))) {
                        throw new IllegalStateException("файл повреждён при отправке");
                    }
                    sent = (sent.isEmpty() ? "\n" : sent) + mark + "\n";
                    p.edit().putString("fw_sent", sent).apply();
                }
                done += pc == ip ? 0 : pc.length;
                Map<String, Object> f = new LinkedHashMap<String, Object>();
                f.put("name", pc.name);
                f.put("size", pc.length);
                f.put("md5", pc.md5);
                list.add(f);
            }
            Map<String, Object> body = new LinkedHashMap<String, Object>();
            body.put("files", list);
            Map<String, Object> st = net.call("POST", "/api/v1/upload/fw/done", body);
            p.edit().putString("fw_sent", "").putString("progress", "").putString("state", Json.str(st, "state"))
                    .putString("text", Json.str(st, "text")).apply();
            clean(dir);
            return true;
        } catch (Throwable t) {
            Online.note(p, "Отправка файлов прошивки прервана: " + t);
            if (OnlineJob.stop) {
                return false; // the confirmed pieces are kept, the next round goes on in a few seconds
            }
            SharedPreferences.Editor e = p.edit().putString("progress", "")
                    .putString("error", "Файлы прошивки не отправлены: " + msg(t));
            if (t instanceof Net.HttpError && ((Net.HttpError) t).code == 409) {
                e.putString("fw_sent", ""); // the server dropped the earlier pieces: send everything again
            }
            e.apply();
            return false;
        } finally {
            OnlineSync.close(shell);
        }
    }

    static String msg(Throwable t) {
        String m = t.getMessage();
        return m == null || m.isEmpty() ? t.getClass().getSimpleName() : m;
    }

    static void clean(File dir) {
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.isDirectory()) {
                    clean(f);
                }
                f.delete();
            }
        }
    }
}

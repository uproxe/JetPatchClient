package vad.dashing.winpatch;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.File;
import java.util.Map;
import vad.dashing.winpatch.device.RootShell;

/**
 * A build assigned in the admin panel: downloaded (continuing after a broken connection), checked against its
 * SHA-256 and installed over this app by the system package manager. The install outlives this process (the app is
 * replaced); the new version reports itself on its first round and the downloaded copy is removed then. While the
 * package manager is still working nothing new is started; a failed install is retried from the same download.
 * Three failed installs of one build stop the tries.
 */
final class OnlineUpdate {
    static final String APK = OnlineSync.W + "/update.apk";
    static final String LOG = OnlineSync.W + "/update.log";

    private OnlineUpdate() {
    }

    /**
     * The install outlives this app (setsid/nohup). update.log on the head unit says how far it got: "start", what
     * the package manager answered and "exit N" once it has finished.
     */
    static String installScript() {
        String job = "'echo start $(date +%s) > " + LOG + "; df /data >> " + LOG + " 2>&1; sleep 2; pm install -r -d "
                + APK + " >> " + LOG + " 2>&1; echo exit $? >> " + LOG + "; rm -f " + APK + "'";
        return "rm -f " + LOG + "\n"
                + "if command -v setsid >/dev/null 2>&1; then\n"
                + "  setsid sh -c " + job + " </dev/null >/dev/null 2>&1 &\n"
                + "else\n"
                + "  nohup sh -c " + job + " </dev/null >/dev/null 2>&1 &\n"
                + "fi\n"
                + "echo started\n";
    }

    /** True when update.log shows an install that started and has not finished yet. */
    static boolean stillInstalling(String log) {
        return log != null && log.startsWith("start") && !log.contains("\nexit ");
    }

    /** The downloaded build, kept until the new version reports itself. */
    static File part(Context ctx, String id) {
        return new File(new File(ctx.getFilesDir(), "online"), "build-" + id + ".apk.part");
    }

    /** The new version is in: the downloaded copy is no longer needed. */
    static void cleanup(Context ctx) {
        File[] old = new File(ctx.getFilesDir(), "online").listFiles();
        if (old != null) {
            for (File f : old) {
                if (f.getName().startsWith("build-")) {
                    f.delete();
                }
            }
        }
    }

    /** Seconds until the next round (0: the usual pause). */
    static long install(Context ctx, final SharedPreferences p, Net net, Map<String, Object> b, String appSha) {
        final String id = Json.str(b, "id");
        final String version = Json.str(b, "version");
        String sha = Json.str(b, "sha256").toLowerCase(java.util.Locale.ROOT);
        long size = Json.num(b, "size");
        if (id.isEmpty() || sha.length() != 64 || size <= 0) {
            return 0;
        }
        if (sha.equals(appSha)) {
            return 30; // already this build; the server learns it on the next round
        }
        int tries = 0;
        // tries count only while the same app keeps failing: an app put in by hand starts over
        if (id.equals(p.getString("inst_build", "")) && appSha.equals(p.getString("inst_app", ""))) {
            try {
                tries = Integer.parseInt(p.getString("inst_tries", "0"));
            } catch (NumberFormatException ignored) {
                // 0
            }
        }
        RootShell shell = null;
        try {
            if (tries > 0) {
                shell = OnlineSync.shell(ctx);
                String log = shell.rootText("cat " + LOG + " 2>/dev/null");
                OnlineSync.close(shell);
                shell = null;
                log = log == null ? "" : log.trim();
                long at = 0;
                try {
                    at = Long.parseLong(p.getString("inst_at", "0"));
                } catch (NumberFormatException ignored) {
                    // 0
                }
                if (stillInstalling(log) && System.currentTimeMillis() - at < 15 * 60 * 1000L) {
                    // the package manager is still at it: a large build takes a while on this head unit
                    p.edit().putString("progress", "Ставлю сборку " + version + "… система ещё устанавливает").apply();
                    return 60;
                }
                // the previous install of this build did not replace the app: say why, once per try
                String said = p.getString("inst_said", "");
                if (!said.equals(id + ":" + tries)) {
                    OnlineSync.report(net, "error", "Сборка " + version + " не встала (попытка " + tries + "): "
                            + (log.isEmpty() ? "нет ответа установщика" : log));
                    p.edit().putString("inst_said", id + ":" + tries).apply();
                }
                if (tries >= 3) {
                    p.edit().putString("progress", "").putString("error", "Сборка " + version
                            + " не ставится. Нажмите «Собрать логи» и пришлите их.").apply();
                    return 6 * 3600;
                }
            }
            File dir = new File(ctx.getFilesDir(), "online");
            if (!dir.isDirectory() && !dir.mkdirs()) {
                throw new IllegalStateException("нет места");
            }
            File[] old = dir.listFiles();
            if (old != null) {
                for (File f : old) {
                    if (f.getName().startsWith("build-") && !f.getName().startsWith("build-" + id + ".")) {
                        f.delete();
                    }
                }
            }
            File part = part(ctx, id);
            final long total = size;
            // a build downloaded for an earlier try is used again, nothing is downloaded twice
            net.download("/api/v1/build/" + id, part, size, new Net.Progress() {
                long shown = -1;

                @Override
                public boolean at(long done, long all) {
                    long mb = done >> 20;
                    if (mb != shown) {
                        shown = mb;
                        p.edit().putString("progress", "Скачиваю сборку " + version + ": " + Online.mb(done) + " из "
                                + Online.mb(total) + " МБ").apply();
                    }
                    return !OnlineJob.stop;
                }
            });
            p.edit().putString("progress", "Проверяю сборку " + version + "…").apply();
            String got = OnlineDevice.digest("SHA-256", part);
            if (!sha.equals(got)) {
                part.delete();
                throw new IllegalStateException("сборка скачалась с ошибкой, скачаю заново");
            }
            String md5 = OnlineDevice.digest("MD5", part);
            p.edit().putString("progress", "Ставлю сборку " + version + "…").putString("inst_build", id)
                    .putString("inst_tries", String.valueOf(tries + 1)).putString("inst_at", String.valueOf(System.currentTimeMillis()))
                    .putString("inst_app", appSha)
                    .apply();
            OnlineSync.report(net, "info", "Ставлю сборку " + version);
            shell = OnlineSync.shell(ctx);
            shell.rootText("mkdir -p " + OnlineSync.W + " && cat " + part.getAbsolutePath() + " > " + APK + " && chmod 644 " + APK);
            // md5sum is on every firmware (sha256sum is not)
            String check = shell.rootText("md5sum " + APK + " 2>/dev/null");
            if (check == null || !check.trim().toLowerCase(java.util.Locale.ROOT).startsWith(md5)) {
                throw new IllegalStateException("не удалось подготовить сборку к установке (копия не совпала: "
                        + (check == null || check.trim().isEmpty() ? "нет md5sum" : check.trim()) + ")");
            }
            shell.writeFile(OnlineSync.W + "/update.sh", installScript().getBytes("UTF-8"));
            shell.rootText("sh " + OnlineSync.W + "/update.sh");
            // this process is replaced in a minute or two; if not, the next round tells what went wrong
            return 120;
        } catch (Throwable t) {
            p.edit().putString("progress", "").putString("error", "Обновление: " + OnlineFiles.msg(t)).apply();
            return 300;
        } finally {
            OnlineSync.close(shell);
        }
    }
}

package vad.dashing.winpatch;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.File;
import java.util.Map;
import vad.dashing.winpatch.device.RootShell;

/**
 * A build assigned in the admin panel: downloaded (continuing after a broken connection), checked against its
 * SHA-256 and installed over this app by the system package manager. The install runs as a job of its own on the head
 * unit (update.job, started by update.sh) and outlives this process, because the app is replaced: the file is streamed
 * into an install session, so nothing has to read it from the app's side, and the plain "pm install" is the fallback.
 * update.log says how far the job got; while it works this app only follows it and shows the step and the seconds. The
 * new version puts its patches in, reports itself on its first round and the downloaded copy is removed then. A failed
 * install is retried from the same download; three failed installs of one build stop the tries until the next start of
 * the head unit or a press of the button.
 */
final class OnlineUpdate {
    static final String APK = OnlineSync.W + "/update.apk";
    static final String LOG = OnlineSync.W + "/update.log";
    /** The logs of earlier installs, the newest 20000 bytes. */
    static final String HISTORY = OnlineSync.W + "/update.history";
    static final String JOB = OnlineSync.W + "/update.job";
    static final String PID = OnlineSync.W + "/update.pid";
    /** update.log and a last line "#alive" while the job runs. */
    static final String LOOK = "cat " + LOG + " 2>/dev/null; P=$(cat " + PID + " 2>/dev/null); "
            + "if [ -n \"$P\" ] && grep -q update.job /proc/$P/cmdline 2>/dev/null; then echo; echo \"#alive\"; fi";
    /** Pause between two looks at the job. */
    static long lookMs = 3000;
    /** A job that works longer than this hangs. */
    static long stuckMs = 10 * 60 * 1000L;

    /** What {@link #LOOK} says: no job seen, working, installed, refused by the system, broken off. */
    static final int NONE = 0;
    static final int WORKING = 1;
    static final int DONE = 2;
    static final int FAILED = 3;
    static final int GONE = 4;

    private OnlineUpdate() {
    }

    /** The job itself: every step is written to update.log; {@code size} = bytes of update.apk. */
    static String jobScript(long size) {
        // out of the app's control groups first: the system ends everything in them when it replaces the app
        return "echo $$ > " + PID + "\n"
                + "for g in /acct /dev/memcg /dev/memcg/apps; do\n"
                + "  if [ -e $g/cgroup.procs ]; then echo $$ > $g/cgroup.procs; fi\n"
                + "done\n"
                + "L=" + LOG + "\n"
                + "A=" + APK + "\n"
                + "echo \"start $(date +%s) up $(cut -d. -f1 /proc/uptime)\" > $L\n"
                + "df /data >> $L 2>&1\n"
                + "R=$(pm install-create -r -S " + size + " 2>&1)\n"
                + "echo \"create: $R\" >> $L\n"
                + "S=${R##*\\[}\n"
                + "S=${S%%]*}\n"
                + "case \"$S\" in ''|*[!0-9]*) S= ;; esac\n"
                + "W=\n"
                + "if [ -n \"$S\" ]; then\n"
                + "  W=$(pm install-write -S " + size + " $S base.apk $A 2>&1)\n"
                + "  echo \"write: $W\" >> $L\n"
                + "fi\n"
                + "case \"$W\" in\n"
                + "  Success*)\n"
                + "    echo \"commit $(date +%s)\" >> $L\n"
                + "    pm install-commit $S >> $L 2>&1\n"
                + "    E=$?\n"
                + "    ;;\n"
                + "  *)\n"
                + "    if [ -n \"$S\" ]; then pm install-abandon $S > /dev/null 2>&1; fi\n"
                + "    echo \"one step $(date +%s)\" >> $L\n"
                + "    pm install -r $A >> $L 2>&1\n"
                + "    E=$?\n"
                + "    ;;\n"
                + "esac\n"
                + "echo \"exit $E\" >> $L\n"
                + "rm -f $A " + PID + "\n";
    }

    /** Starts the job on its own and waits up to 10 s until it has written its first line. */
    static String startScript() {
        return "trap '' HUP\n"
                + "if [ -f " + LOG + " ]; then\n"
                + "  { tail -c 20000 " + HISTORY + " 2>/dev/null; echo; cat " + LOG + "; } > " + HISTORY + ".new\n"
                + "  mv -f " + HISTORY + ".new " + HISTORY + "\n"
                + "fi\n"
                + "rm -f " + LOG + " " + PID + "\n"
                + "if command -v setsid >/dev/null 2>&1; then\n"
                + "  setsid sh " + JOB + " </dev/null >/dev/null 2>&1 &\n"
                + "else\n"
                + "  sh " + JOB + " </dev/null >/dev/null 2>&1 &\n"
                + "fi\n"
                + "i=0\n"
                + "while [ ! -s " + LOG + " ] && [ $i -lt 40 ]; do\n"
                + "  sleep 0.25 2>/dev/null || sleep 1\n"
                + "  i=$((i+1))\n"
                + "done\n"
                + "if [ -s " + LOG + " ]; then echo started; else echo silent; fi\n";
    }

    static int state(String look) {
        String s = look == null ? "" : look.trim();
        int e = s.indexOf("\nexit ");
        if (e >= 0) {
            return s.startsWith("exit 0", e + 1) ? DONE : FAILED;
        }
        if (s.endsWith("#alive")) {
            return WORKING;
        }
        return s.isEmpty() ? NONE : GONE;
    }

    /** The step the job is at, for the screen. */
    static String step(String look) {
        String s = look == null ? "" : look;
        if (s.contains("\ncommit ") || s.contains("\none step ")) {
            return "система устанавливает";
        }
        return s.contains("\ncreate: ") ? "передаю файл системе" : "готовлю";
    }

    static String brief(String look) {
        String s = (look == null ? "" : look).replace("#alive", "").trim();
        return s.isEmpty() ? "нет ответа установщика" : s;
    }

    static int number(SharedPreferences p, String key) {
        try {
            return Integer.parseInt(p.getString(key, "0"));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /**
     * Follows a running job and shows its step until this app is replaced. Returns the seconds until the next round
     * when it is not: the job ended, broke off or hangs (the next round says why).
     */
    static long follow(Context ctx, SharedPreferences p, String version) {
        long at = System.currentTimeMillis();
        try {
            at = Long.parseLong(p.getString("inst_at", "0"));
        } catch (NumberFormatException ignored) {
            // from now
        }
        long from = System.currentTimeMillis();
        long done = 0;
        int misses = 0;
        RootShell shell = null;
        try {
            while (!OnlineJob.stop) {
                String look;
                try {
                    if (shell == null) {
                        shell = OnlineSync.shell(ctx);
                    }
                    look = shell.rootText(LOOK);
                    misses = 0;
                } catch (Throwable t) {
                    misses++;
                    OnlineSync.close(shell);
                    shell = null;
                    look = null;
                }
                long now = System.currentTimeMillis();
                if (look != null) {
                    int st = state(look);
                    if (st == DONE) {
                        // the system replaces the app a moment after it says so
                        if (done == 0) {
                            done = now;
                        } else if (now - done > lookMs * 10) {
                            return 5;
                        }
                    } else if (st != WORKING && now - from > lookMs * 5) {
                        return 5;
                    }
                    p.edit().putString("progress", "Ставлю сборку " + version + ": " + step(look) + "… "
                            + Math.max(0, now - at) / 1000 + " с").apply();
                } else if (misses >= 5) {
                    return 30;
                }
                if (now - at > stuckMs) {
                    return 5;
                }
                Thread.sleep(lookMs);
            }
            return 30;
        } catch (InterruptedException e) {
            return 30;
        } finally {
            OnlineSync.close(shell);
        }
    }

    /** The downloaded build, kept until the new version reports itself. */
    static File part(Context ctx, String id) {
        return new File(new File(ctx.getFilesDir(), "online"), "build-" + id + ".apk");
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

    /** A different ID or hash clears the block automatically. No manual install of the rejected file. */
    private static long reject(Context ctx,SharedPreferences p,Net net,String id,String sha,String why) {
        String key=id+":"+sha;
        boolean first=!key.equals(p.getString("client_block",""));
        p.edit().putString("progress","").putString("loading","").putString("hand","")
            .putString("client_block",key).putString("client_why",why).putString("error",why).apply();
        cleanup(ctx);
        if(first){ Online.note(p,why); OnlineSync.report(net,"error",why); }
        return 0;
    }

    /** Seconds until the next round (0: the usual pause). */
    static long install(Context ctx, final SharedPreferences p, Net net, Map<String, Object> b, String appSha) {
        final String id = Json.str(b, "id");
        final String version = Json.str(b, "version");
        String sha = Json.str(b, "sha256").toLowerCase(java.util.Locale.ROOT);
        final long apkSize = Json.num(b,"size");
        final long size = Json.num(b, "data_size");
        final String dataSha = Json.str(b,"data_sha256");
        if (!Vehicle.supported(android.os.Build.VERSION.INCREMENTAL) ||
                !id.matches("[0-9a-f]{16}") || !sha.matches("[0-9a-f]{64}") ||
                !DataPacket.FORMAT.equals(Json.str(b,"format")) || !dataSha.matches("[0-9a-f]{64}") ||
                size<=20 || size>DataPacket.LIMIT || apkSize<=DataPacket.BASE || apkSize>DataPacket.LIMIT ||
                (Json.num(b,"code")==253 && !DataPacket.RELEASE.equals(sha))) {
            p.edit().putString("error","Нужен пакет JPD1 для V00.05.09. Проверьте сборку на сервере.")
                .putString("hand","").putString("loading","").apply();
            return 300;
        }
        if (sha.equals(appSha)) {
            return 30; // already this build; the server learns it on the next round
        }
        if (OnlineFw.older(version) || Json.num(b,"code") <= OnlineFw.CODE)
            return reject(ctx,p,net,id,sha,"Нужна полная сборка JetPatch 2.4.3 или новее.");
        if ((id+":"+sha).equals(p.getString("client_block",""))) {
            p.edit().putString("error",p.getString("client_why","")).putString("hand","").apply();
            return 0;
        }
        if (Online.cancelled(p, id)) {
            return 0; // cancelled on the head unit: waits for the user or for another build
        }
        if (!id.equals(p.getString("hand", ""))) {
            p.edit().putString("hand", "").apply();
        }
        // tries count only while the same app keeps failing: an app put in by hand starts over
        int tries = id.equals(p.getString("inst_build", "")) && appSha.equals(p.getString("inst_app", ""))
                ? number(p, "inst_tries") : 0;
        RootShell shell = null;
        boolean started = false;
        File part = part(ctx, id);
        File packet = new File(part.getParentFile(),"build-"+id+"."+dataSha+".jpd");
        long had = -1;
        try {
            if (tries > 0) {
                shell = OnlineSync.shell(ctx);
                String log = shell.rootText(LOOK);
                long at = 0;
                try {
                    at = Long.parseLong(p.getString("inst_at", "0"));
                } catch (NumberFormatException ignored) {
                    // 0
                }
                int st = state(log);
                boolean stuck = st == WORKING && System.currentTimeMillis() - at > stuckMs;
                if (st == WORKING && !stuck) {
                    OnlineSync.close(shell);
                    shell = null;
                    return follow(ctx, p, version);
                }
                if (stuck) {
                    log = log + "\n" + shell.rootText("ps -A 2>/dev/null | grep -i -E \"dex2oat|installd| pm| cmd\"; "
                            + "P=$(cat " + PID + "); kill -9 $P 2>/dev/null; rm -f " + PID);
                }
                OnlineSync.close(shell);
                shell = null;
                // the previous install of this build did not replace the app: say why, once per try
                if (!p.getString("inst_said", "").equals(id + ":" + tries)) {
                    OnlineSync.report(net, "error", "Сборка " + version + " не встала (попытка " + tries + ", "
                            + (stuck ? "зависла" : st == GONE ? "установка прервана"
                            : st == DONE ? "система ответила «готово», но программа не заменилась"
                            : st == NONE ? "установка не началась" : "отказ системы") + "): " + brief(log));
                    p.edit().putString("inst_said", id + ":" + tries).putString("hand", id).apply();
                }
                if (tries >= 3) {
                    p.edit().putString("progress", "").putString("error", "Сборка " + version
                            + " не ставится, причина отправлена на сервер. Попробую ещё раз после перезагрузки ГУ."
                            + OnlineFw.HAND_HINT).apply();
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
                    if (f.getName().startsWith("build-") && !f.equals(part) && !f.equals(packet)) {
                        f.delete();
                    }
                }
            }
            boolean restored = part.isFile() && part.length()==apkSize &&
                    sha.equals(OnlineDevice.digest("SHA-256",part));
            if (!restored) {
                part.delete();
                if(dir.getUsableSpace() < (size-Math.min(packet.length(),size))+apkSize+(64L<<20))
                    throw new IllegalStateException("Освободите место в памяти ГУ");
                final long total = size;
                if (!Online.startLoad(p, id)) {
                    return 0;
                }
                had = PackageParts.received(packet,size);
                final long from = had;
                final long began = System.currentTimeMillis();
                if (had < size) {
                    Online.note(p, "Скачиваю пакет " + version + ": есть " + had + " из " + size + " байт");
                }
                // a build downloaded for an earlier try is used again, nothing is downloaded twice
                net.download("/api/v1/data/" + id, packet, size, dataSha, new Net.Progress() {
                    long shown = -1;

                    @Override
                    public boolean at(long done, long all) {
                        if (Online.cancelled(p, id)) {
                            return false;
                        }
                        long mb = done >> 20;
                        if (mb != shown) {
                            shown = mb;
                            p.edit().putString("progress", "Скачиваю пакет " + version + ": " + Online.mb(done) + " из "
                                    + Online.mb(total) + " МБ" + Online.left(done - from, System.currentTimeMillis() - began, total - done))
                                    .putString("download", version + ": " + done + " из " + total + " байт, за этот заход "
                                            + (done - from) + " байт за " + (System.currentTimeMillis() - began) / 1000 + " с")
                                    .apply();
                        }
                        return !OnlineJob.stop;
                    }
                });
                if (had < size) {
                    Online.note(p, "Сборка " + version + " скачана, " + (size - had) + " байт за "
                            + (System.currentTimeMillis() - began) / 1000 + " с");
                }
                if (!Online.endLoad(p, id)) {
                    throw new java.io.IOException("stopped");
                }
                p.edit().putString("progress", "Проверяю пакет " + version + "…").apply();
                p.edit().putString("progress","Собираю JetPatch из проверенных файлов…").apply();
                try (PackageParts parts=new PackageParts(packet,size,net.token,dataSha)) {
                    DataPacket.restore(parts,ctx.getAssets().open("jetpatch.base"),part,apkSize,sha,dataSha);
                } catch (java.io.IOException ex) {
                    if(!OnlineJob.stop)packet.delete();
                    throw ex;
                }
            }
            packet.delete();
            if (OnlineJob.stop || Online.cancelled(p,id)) return OnlineSync.GO_ON;
            String problem=ReleaseCheck.inspect(ctx,part,version,Json.num(b,"code"));
            if(problem!=null)return reject(ctx,p,net,id,sha,problem);
            p.edit().putString("client_block","").putString("client_why","").putString("client_sha",sha).apply();
            String md5 = OnlineDevice.digest("MD5", part);
            started = true;
            p.edit().putString("progress", "Ставлю сборку " + version + ": готовлю…").apply();
            shell = OnlineSync.shell(ctx);
            p.edit().putString("inst_build", id).putString("inst_tries", String.valueOf(tries + 1))
                    .putString("inst_at", String.valueOf(System.currentTimeMillis())).putString("inst_app", appSha)
                    .putString("inst_said", "").putString("inst_sha", sha).apply();
            OnlineSync.report(net, "info", "Ставлю сборку " + version + (tries > 0 ? " (попытка " + (tries + 1) + ")" : ""));
            shell.rootText("umask 077; mkdir -p " + OnlineSync.W + " && cat " + part.getAbsolutePath() + " > " + APK + " && chmod 600 " + APK);
            // md5sum is on every firmware (sha256sum is not)
            String check = shell.rootText("md5sum " + APK + " 2>/dev/null");
            if (check == null || !check.trim().toLowerCase(java.util.Locale.ROOT).startsWith(md5)) {
                throw new IllegalStateException("не удалось подготовить сборку к установке (копия не совпала: "
                        + (check == null || check.trim().isEmpty() ? "нет md5sum" : check.trim()) + ")");
            }
            shell.writeFile(JOB, jobScript(apkSize).getBytes("UTF-8"));
            shell.writeFile(OnlineSync.W + "/update.sh", startScript().getBytes("UTF-8"));
            boolean runs = false;
            for (int i = 0; i < 3 && !runs; i++) {
                runs = String.valueOf(shell.rootText("sh " + OnlineSync.W + "/update.sh")).contains("started");
            }
            Online.note(p, "Установка сборки " + version + ", попытка " + (tries + 1) + (runs ? ": началась" : ": не запускается"));
            if (!runs) {
                throw new IllegalStateException("установка на ГУ не запускается");
            }
            OnlineSync.close(shell);
            shell = null;
            return follow(ctx, p, version);
        } catch (Throwable t) {
            if (!started && had >= 0 && Online.cancelled(p, id)) {
                p.edit().putString("progress", "").putString("error", "").apply();
                OnlineSync.report(net, "info", "Загрузка сборки " + version + " отменена на ГУ, скачано " + Online.mb(packet.length())
                        + " из " + Online.mb(size) + " МБ");
                return 0;
            }
            Online.note(p, (started ? "Установка прервана: " : "Загрузка прервана: ") + t
                    + (had >= 0 && !started ? ", скачано " + packet.length() + " из " + size + " байт" : ""));
            if (!started && had >= 0) {
                // the download was cut by the system's time limit for a job or by the network: what is here is kept and
                // it goes on from there at once; only a try that brought nothing waits
                if (OnlineJob.stop) {
                    return OnlineSync.GO_ON;
                }
                if (t instanceof java.io.IOException && !(t instanceof Net.HttpError) && packet.length() > had) {
                    return 10;
                }
            }
            // (an error of the download is never one of ADB, whatever numbers are in its text)
            boolean adb = (started || had < 0) && adbTrouble(t);
            if (adb) {
                adbReport(p, net);
            }
            p.edit().putString("progress", "").putString("error", adb
                    ? "Магнитола не включает ADB, без него не поставить. Повторю через минуту. Если не поможет, перезагрузите ГУ."
                    : "Обновление: " + OnlineFiles.msg(t))
                    .putString("hand", started ? id : p.getString("hand", "")).apply();
            return adb ? 60 : 300;
        } finally {
            OnlineSync.close(shell);
        }
    }

    /** The head unit's own ADB, which gives root, did not answer. */
    static boolean adbTrouble(Throwable t) {
        String m = String.valueOf(t.getMessage());
        return t instanceof java.io.IOException && (m.contains("ADB") || m.contains("5555"));
    }

    /** Tells the server once per start of the head unit what its ADB switches say. */
    static void adbReport(SharedPreferences p, Net net) {
        String boot = Online.bootId();
        if (!boot.isEmpty() && boot.equals(p.getString("adb_said", ""))) {
            return;
        }
        StringBuilder b = new StringBuilder("ADB магнитолы не включился:");
        for (String k : new String[] {"init.svc.adbd", "sys.usb.config", "sys.usb.state", "persist.sys.usb.config",
                "persist.adb.tcp.port", "service.adb.tcp.port"}) {
            b.append(' ').append(k).append('=').append(OnlineDevice.sysprop(k));
        }
        OnlineSync.report(net, "error", b.toString());
        p.edit().putString("adb_said", boot).apply();
    }
}

package vad.dashing.winpatch;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import java.io.File;
import java.io.FileInputStream;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Updates over the internet: the «Запросить установку» request, its state for the screen, and the background checks
 * (JobScheduler, so the app does not have to be open). The work itself is in OnlineSync.
 */
final class Online {
    static final String PREFS = "jetpatch_online";
    static final int JOB_SYNC = 0x4a5001;
    static final int JOB_WATCH = 0x4a5002;

    private Online() {
    }

    static boolean enabled() {
        return OnlineConfig.enabled();
    }

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, 0);
    }

    static boolean requested(Context ctx) {
        return "1".equals(prefs(ctx).getString("requested", ""));
    }

    /** Random token of this head unit, created once; the server knows it only as a hash. */
    static String token(SharedPreferences p) {
        String t = p.getString("token", "");
        if (t.length() == 64) {
            return t;
        }
        byte[] b = new byte[32];
        new SecureRandom().nextBytes(b);
        t = OnlineDevice.hex(b);
        p.edit().putString("token", t).apply();
        return t;
    }

    /** The «Запросить установку» button. */
    static void request(Context ctx) {
        SharedPreferences p = prefs(ctx);
        token(p);
        p.edit().putString("requested", "1").putString("text", "Отправляю заявку…").putString("error", "").apply();
        schedule(ctx, 0);
    }

    /**
     * The button on the screen: also gives an update that failed three times another chance and sends a rejected
     * request again.
     */
    static void retryNow(Context ctx) {
        SharedPreferences p = prefs(ctx);
        moreTries(p);
        if ("rejected".equals(p.getString("state", ""))) {
            // without the id the next round registers again: the server knows the head unit by its token
            p.edit().putString("id", "").putString("state", "").putString("text", "Отправляю заявку ещё раз…").apply();
        }
        resume(prefs(ctx));
        checkNow(ctx);
    }

    /** A build is being downloaded (also in a pause between two tries): it can be cancelled. */
    static boolean loading(Context ctx) {
        return !prefs(ctx).getString("loading", "").isEmpty();
    }

    /** The download of the build the server offers was cancelled here. */
    static boolean cancelled(Context ctx) {
        SharedPreferences p = prefs(ctx);
        return !p.getString("cancelled", "").isEmpty() && "update".equals(p.getString("state", "")) && oldOffer(p).isEmpty();
    }

    /** The version the server offers when it is older than this app (it is not put in then), else empty. */
    static String oldOffer(SharedPreferences p) {
        String ready = "Готова сборка ";
        String text = p.getString("text", "");
        if (!"update".equals(p.getString("state", "")) || !text.startsWith(ready)) {
            return "";
        }
        String version = text.substring(ready.length()).trim();
        return OnlineFw.older(version) ? version : "";
    }

    static boolean cancelled(SharedPreferences p, String build) {
        return build.equals(p.getString("cancelled", ""));
    }

    /**
     * «Отменить загрузку»: the running download stops, nothing starts it again on its own (neither the next check nor
     * a restart of the head unit) until the user asks for it or the server offers another build. What has been
     * downloaded is kept.
     */
    static synchronized void cancel(Context ctx) {
        SharedPreferences p = prefs(ctx);
        String build = p.getString("loading", "");
        if (build.isEmpty()) {
            return; // it has just finished
        }
        p.edit().putString("cancelled", build).putString("loading", "").putString("progress", "").putString("error", "").apply();
        note(p, "Загрузка отменена на ГУ");
    }

    private static synchronized void resume(SharedPreferences p) {
        String build = p.getString("cancelled", "");
        if (!build.isEmpty()) {
            p.edit().putString("cancelled", "").putString("loading", build).apply();
            note(p, "Загрузка продолжена на ГУ");
        }
    }

    /** Before a download; false when this build was cancelled. */
    static synchronized boolean startLoad(SharedPreferences p, String build) {
        if (cancelled(p, build)) {
            return false;
        }
        p.edit().putString("cancelled", "").putString("loading", build).apply();
        return true;
    }

    /** The build is here: from now on it cannot be cancelled. False when it was cancelled a moment ago. */
    static synchronized boolean endLoad(SharedPreferences p, String build) {
        if (cancelled(p, build)) {
            return false;
        }
        p.edit().putString("loading", "").apply();
        return true;
    }

    private static void moreTries(SharedPreferences p) {
        if (OnlineUpdate.number(p, "inst_tries") >= 3) {
            p.edit().putString("inst_tries", "0").putString("error", "").apply();
        }
    }

    static void checkNow(Context ctx) {
        prefs(ctx).edit().putString("error", "").apply();
        if (OnlineJob.askAgain()) {
            return; // a new job with the same id would stop the running one, and its download with it
        }
        schedule(ctx, 0);
    }

    static void schedule(Context ctx, long delayMs) {
        schedule(ctx, delayMs, true);
    }

    /** {@code network} = false: also without the internet (the patches of a new version go in from its own files). */
    static void schedule(Context ctx, long delayMs, boolean network) {
        try {
            JobScheduler js = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            JobInfo.Builder b = new JobInfo.Builder(JOB_SYNC, new ComponentName(ctx, OnlineJob.class))
                    .setPersisted(true);
            if (network) {
                b.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY);
            }
            if (delayMs > 0) {
                b.setMinimumLatency(delayMs);
            }
            js.schedule(b.build());
        } catch (Throwable ignored) {
            // next app start or boot
        }
    }

    static void scheduleWatch(Context ctx, long delayMs) {
        try {
            JobScheduler js = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            js.schedule(new JobInfo.Builder(JOB_WATCH, new ComponentName(ctx, OnlineJob.class))
                    .setMinimumLatency(delayMs).setOverrideDeadline(delayMs + 60000).setPersisted(true).build());
        } catch (Throwable ignored) {
            // no check this time
        }
    }

    static String bootId() {
        try {
            FileInputStream in = new FileInputStream(new File("/proc/sys/kernel/random/boot_id"));
            try {
                byte[] b = new byte[64];
                int n = in.read(b);
                return n > 0 ? new String(b, 0, n, "UTF-8").trim() : "";
            } finally {
                in.close();
            }
        } catch (Throwable t) {
            return "";
        }
    }

    /**
     * BootReceiver hook (boot, app updated). After the first boot with patches put in by an update, the crash check
     * runs a few minutes later.
     */
    static void onBoot(Context ctx, String action) {
        if (!enabled() || ctx == null || "android.intent.action.LOCKED_BOOT_COMPLETED".equals(action)) {
            return; // the app's settings are readable from BOOT_COMPLETED on
        }
        SharedPreferences p = prefs(ctx);
        if ("android.intent.action.MY_PACKAGE_REPLACED".equals(action)) {
            boolean byServer = !p.getString("inst_sha", "").isEmpty();
            p.edit().putString("progress", "").putString("error", "").putString("hand", "")
                    .putString("loading", "").apply();
            if (requested(ctx) && byServer) {
                // the screen comes back at once and says that the patches are being put in
                OnlineFw.replaced(ctx);
                schedule(ctx, 4000, false);
            } else if (requested(ctx)) {
                schedule(ctx, 5000);
            }
            return;
        }
        String applied = p.getString("applied_boot", "");
        if ("1".equals(p.getString("reboot_wait", "")) && !applied.isEmpty() && !applied.equals(bootId())) {
            p.edit().putString("reboot_wait", "").putString("watch", "1").apply();
        }
        if ("1".equals(p.getString("watch", ""))) {
            scheduleWatch(ctx, 4 * 60 * 1000L);
        }
        if (requested(ctx)) {
            moreTries(p);
            schedule(ctx, 60 * 1000L);
        }
    }

    /**
     * The online part's own diary, the newest 12000 characters: logcat keeps only some minutes, and a slow or broken
     * update takes longer. It goes into the logs; the server address never does.
     */
    static void note(SharedPreferences p, String text) {
        try {
            synchronized (Online.class) {
                String t = text.replace('\n', ' ');
                String host = OnlineConfig.server().replaceFirst("^https://", "").replaceFirst(":[0-9]+$", "");
                if (!host.isEmpty()) {
                    t = t.replace(host, "сервер");
                }
                String all = p.getString("diary", "")
                        + new SimpleDateFormat("dd.MM HH:mm:ss", Locale.ROOT).format(new Date()) + " " + t + "\n";
                while (all.length() > 12000 && all.indexOf('\n') < all.length() - 1) {
                    all = all.substring(all.indexOf('\n') + 1);
                }
                p.edit().putString("diary", all).apply();
            }
        } catch (Throwable ignored) {
            // only a diary
        }
    }

    /** « · осталось около 4 мин» from what has moved so far; empty while it is too early to tell. */
    static String left(long moved, long ms, long rest) {
        if (ms < 5000 || moved < 1 << 20 || rest <= 0) {
            return "";
        }
        long sec = (long) ((double) rest * ms / moved / 1000);
        return sec < 60 ? " · осталось меньше минуты" : " · осталось около " + (sec + 30) / 60 + " мин";
    }

    /** The short number of the request, the same as in the admin panel; "" before the server has given one. */
    static String number(SharedPreferences p) {
        String id = p.getString("id", "");
        return id.length() < 4 ? "" : id.substring(0, 4).toUpperCase(Locale.ROOT);
    }

    static String mb(long bytes) {
        return String.format(Locale.ROOT, "%d", (bytes + (1 << 19)) >> 20);
    }

    /** One or two lines for the button. */
    static String buttonText(Context ctx) {
        if (!requested(ctx)) {
            return "Запросить установку через интернет";
        }
        SharedPreferences p = prefs(ctx);
        String progress = p.getString("progress", "");
        String error = p.getString("error", "");
        String state = p.getString("state", "");
        String text = p.getString("text", "");
        String line;
        if (!progress.isEmpty()) {
            line = progress;
        } else if ("1".equals(p.getString("reboot_wait", "")) && "installed".equals(state)) {
            line = "Обновление стоит, заработает после перезапуска ГУ";
        } else if (!oldOffer(p).isEmpty()) {
            line = "на сервере старая сборка " + oldOffer(p) + ", у вас новее. Не ставлю";
        } else if (cancelled(ctx)) {
            line = "Загрузка отменена. Скачанная часть сохранена, можно продолжить позже";
        } else if (!text.isEmpty()) {
            line = text;
        } else {
            line = "Связываюсь с сервером…";
        }
        if (!error.isEmpty()) {
            line += "\n" + error;
        }
        return "Обновления: " + line;
    }
}

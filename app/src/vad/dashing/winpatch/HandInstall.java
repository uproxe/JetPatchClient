package vad.dashing.winpatch;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * «Установить вручную»: when a downloaded build does not go in on its own, hands it to the system's installer, whose
 * window the user confirms. Needs no root.
 */
final class HandInstall {
    private static final String STATUS = "android.content.pm.extra.STATUS";
    private static final String MESSAGE = "android.content.pm.extra.STATUS_MESSAGE";
    private static final String SESSION = "android.content.pm.extra.SESSION_ID";
    private static final String CONFIRM = "android.content.pm.action.CONFIRM_PERMISSIONS";
    static volatile boolean busy;
    private static volatile int session = -1;

    private HandInstall() {
    }

    /** The checked build that did not go in, or null. */
    static File build(Context ctx) {
        String sha = Online.prefs(ctx).getString("hand", "");
        File f = sha.isEmpty() ? null : OnlineUpdate.part(ctx, sha);
        return f != null && f.isFile() ? f : null;
    }

    static void start(final Context ctx) {
        final File apk = build(ctx);
        if (apk == null || busy) {
            return;
        }
        busy = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                SharedPreferences p = Online.prefs(ctx);
                try {
                    p.edit().putString("error", "").putString("progress", "Готовлю установку…").apply();
                    hand(ctx, apk);
                    p.edit().putString("progress", "Подтвердите установку в окне системы").apply();
                } catch (Throwable t) {
                    said(ctx, OnlineFiles.msg(t));
                } finally {
                    busy = false;
                }
            }
        }, "jp-hand").start();
    }

    static void hand(Context ctx, File apk) throws Exception {
        if(!Vehicle.supported(android.os.Build.VERSION.INCREMENTAL)) throw new IllegalStateException("Нужна V00.05.09");
        String sha=Online.prefs(ctx).getString("client_sha","");
        if(sha.isEmpty() || !sha.equals(OnlineDevice.digest("SHA-256",apk)))
            throw new IllegalStateException("Файл установки изменился. Проверьте обновления ещё раз.");
        String problem=ReleaseCheck.inspect(ctx,apk,null,0);
        if(problem!=null)throw new IllegalStateException(problem);
        PackageInstaller pi = ctx.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        sp.setAppPackageName(ctx.getPackageName());
        sp.setSize(apk.length());
        int id = pi.createSession(sp);
        PackageInstaller.Session s = pi.openSession(id);
        try {
            OutputStream o = s.openWrite("base.apk", 0, apk.length());
            InputStream in = new FileInputStream(apk);
            try {
                byte[] buf = new byte[262144];
                int n;
                while ((n = in.read(buf)) > 0) {
                    o.write(buf, 0, n);
                }
                s.fsync(o);
            } finally {
                in.close();
                o.close();
            }
            session = id;
            Intent back = new Intent();
            back.setClassName(ctx.getPackageName(), "vad.dashing.winpatch.MainActivity");
            back.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            s.commit(PendingIntent.getActivity(ctx, id, back, PendingIntent.FLAG_UPDATE_CURRENT).getIntentSender());
        } finally {
            s.close();
        }
    }

    /** The system's answer to the session, brought to the screen: its window to confirm in, or how it ended. */
    static void answer(Context ctx, Intent i) {
        // only for the session started here: the screen can be opened by any app
        if (i == null || !i.hasExtra(STATUS) || session < 0 || i.getIntExtra(SESSION, -1) != session) {
            return;
        }
        int st = i.getIntExtra(STATUS, PackageInstaller.STATUS_FAILURE);
        if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent ask = (Intent) i.getParcelableExtra(Intent.EXTRA_INTENT);
            if (ask != null && CONFIRM.equals(ask.getAction())) {
                ctx.startActivity(ask);
            }
            return;
        }
        session = -1;
        if (st != PackageInstaller.STATUS_SUCCESS) {
            String m = i.getStringExtra(MESSAGE);
            said(ctx, st == PackageInstaller.STATUS_FAILURE_ABORTED ? "отменено" : m == null || m.isEmpty() ? "код " + st : m);
        }
    }

    private static void said(Context ctx, final String why) {
        final SharedPreferences p = Online.prefs(ctx);
        p.edit().putString("progress", "").putString("error", "Установка вручную: " + why).apply();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    OnlineSync.report(OnlineSync.net(p), "error", "Установка вручную не прошла: " + why);
                } catch (Throwable ignored) {
                    // it is on the screen
                }
            }
        }, "jp-said").start();
    }
}

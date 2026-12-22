package vad.dashing.winpatch;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.content.Context;
import java.util.concurrent.atomic.AtomicBoolean;

/** Background check of the update server and the crash check after an update; runs without the app on screen. */
public final class OnlineJob extends JobService {
    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    static volatile boolean stop;

    @Override
    public boolean onStartJob(final JobParameters params) {
        final Context ctx = getApplicationContext() != null ? getApplicationContext() : this;
        final int id = params.getJobId();
        if (!RUNNING.compareAndSet(false, true)) {
            return false;
        }
        stop = false;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    if (id == Online.JOB_WATCH) {
                        OnlineFw.watch(ctx);
                    } else {
                        long next = OnlineSync.run(ctx);
                        if (next > 0) {
                            Online.schedule(ctx, next * 1000L);
                        }
                    }
                } catch (Throwable t) {
                    Online.prefs(ctx).edit().putString("error", "Ошибка: " + t.getClass().getSimpleName()).apply();
                    Online.schedule(ctx, 15 * 60 * 1000L);
                } finally {
                    RUNNING.set(false);
                    try {
                        jobFinished(params, false);
                    } catch (Throwable ignored) {
                        // already stopped
                    }
                }
            }
        }, "jp-online").start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        stop = true; // network lost or time is up: the running step stops, the next check continues
        return true;
    }
}

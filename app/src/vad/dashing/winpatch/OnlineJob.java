package vad.dashing.winpatch;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.content.Context;
import java.util.concurrent.atomic.AtomicBoolean;

/** Background check of the update server and the crash check after an update; runs without the app on screen. */
public final class OnlineJob extends JobService {
    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    static volatile boolean stop;
    /** A round with the server is under way: it must not be replaced by a new one (that would stop its download). */
    private static boolean syncing;
    /** Someone asked for a check during that round: the next one follows at once. */
    private static boolean again;

    /** True when a round is under way; another one then follows right after it. */
    static synchronized boolean askAgain() {
        again |= syncing;
        return syncing;
    }

    private static synchronized boolean working() {
        return syncing;
    }

    static synchronized void begin() {
        syncing = true;
        again = false;
    }

    /** Ends the round; returns the seconds until the next one. */
    static synchronized long end(long next) {
        long n = again ? OnlineSync.GO_ON : next;
        syncing = false;
        again = false;
        return n;
    }

    @Override
    public boolean onStartJob(final JobParameters params) {
        final Context ctx = getApplicationContext() != null ? getApplicationContext() : this;
        final int id = params.getJobId();
        if (!RUNNING.compareAndSet(false, true)) {
            // the other job is at work: the crash check comes a minute later, a check of the server right after it
            if (id == Online.JOB_WATCH) {
                Online.scheduleWatch(ctx, 60 * 1000L);
            } else if (!askAgain()) {
                Online.schedule(ctx, 30 * 1000L);
            }
            return false;
        }
        stop = false;
        if (id != Online.JOB_WATCH) {
            begin();
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    if (id == Online.JOB_WATCH) {
                        OnlineFw.watch(ctx);
                    } else {
                        long next = 15 * 60;
                        try {
                            next = OnlineSync.run(ctx);
                        } finally {
                            synchronized (OnlineJob.class) { // a button pressed now schedules after this, not before
                                next = end(next);
                                if (next > 0) {
                                    Online.schedule(ctx, next * 1000L);
                                }
                            }
                        }
                    }
                } catch (Throwable t) {
                    Online.note(Online.prefs(ctx), "Ошибка: " + t);
                    Online.prefs(ctx).edit().putString("error", "Ошибка: " + t.getClass().getSimpleName()).apply();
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
        if (working()) { // scheduling the next round stops the finished one, too
            Online.note(Online.prefs(this), "Система остановила фоновую задачу");
        }
        stop = true; // network lost or the system's 10 minutes for a job are up: the step stops, OnlineSync goes on at once
        return true;
    }
}

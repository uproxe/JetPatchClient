package vad.dashing.winpatch.overlay;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Same name as in the full app, so the full build replaces it in place. */
public final class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
            vad.dashing.winpatch.OnlinePublic.onBoot(app, intent != null ? intent.getAction() : null);
        } catch (Throwable ignored) {
            // next start
        }
    }
}

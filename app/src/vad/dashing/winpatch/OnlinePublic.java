package vad.dashing.winpatch;

import android.content.Context;

/** Entry for the boot receiver, which lives in another package. */
public final class OnlinePublic {
    private OnlinePublic() {
    }

    public static void onBoot(Context ctx, String action) {
        Online.onBoot(ctx, action);
    }
}

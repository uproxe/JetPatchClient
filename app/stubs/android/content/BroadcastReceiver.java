package android.content;
public abstract class BroadcastReceiver { public final PendingResult goAsync() { return null; } public void onReceive(Context c, Intent i) {}
  public static class PendingResult { public final void finish() {} } }

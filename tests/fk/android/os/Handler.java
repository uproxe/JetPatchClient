package android.os;
public class Handler { public Handler(Looper l) {} public final boolean post(Runnable r) { r.run(); return true; } public final boolean postDelayed(Runnable r, long d) { r.run(); return true; } }

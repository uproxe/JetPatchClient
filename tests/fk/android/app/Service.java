package android.app;
public abstract class Service extends android.content.Context { public static android.content.Context app;
  public android.content.Context getApplicationContext() { return app; }
  public android.content.SharedPreferences getSharedPreferences(String n, int m) { return app.getSharedPreferences(n, m); } }

package android.app;
/** Keeps its content view, so the test can read the screen. */
public class Activity extends android.content.Context { public static final int RESULT_OK = -1; public android.view.View content;
  protected void onCreate(android.os.Bundle b) {} protected void onNewIntent(android.content.Intent i) {} public android.content.Intent getIntent() { return null; } protected void onResume() {} protected void onPause() {}
  public void setContentView(android.view.View v) { content = v; }
  public android.content.Context getApplicationContext() { return Service.app; }
  public android.content.SharedPreferences getSharedPreferences(String n, int m) { return Service.app.getSharedPreferences(n, m); }
  public java.io.File getFilesDir() { return Service.app.getFilesDir(); } public Object getSystemService(String n) { return Service.app.getSystemService(n); } }

package android.content;
public abstract class Context {
  public static final String NOTIFICATION_SERVICE = "notification";
  public static final String JOB_SCHEDULER_SERVICE = "jobscheduler";
  public String getPackageCodePath() { return null; }
  public ContentResolver getContentResolver() { return null; }
  public Context getApplicationContext() { return null; }
  public String getPackageName() { return null; }
  public void startActivity(Intent i) {}
  public android.content.pm.PackageManager getPackageManager() { return null; }
  public Object getSystemService(String n) { return null; }
  public SharedPreferences getSharedPreferences(String n, int m) { return null; }
  public java.io.File getFilesDir() { return null; }
  public java.io.File[] getExternalFilesDirs(String type) { return null; }
  public java.io.File getExternalFilesDir(String type) { return null; }
  public android.content.res.AssetManager getAssets() { return null; }
  public android.content.res.Resources getResources() { return null; }
}

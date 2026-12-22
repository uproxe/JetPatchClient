package android.app;
public class Activity extends android.content.Context { public static final int RESULT_OK = -1;
  protected void onCreate(android.os.Bundle b) {} protected void onNewIntent(android.content.Intent i) {} public android.content.Intent getIntent() { return null; } protected void onResume() {} protected void onPause() {} protected void onDestroy() {} protected void onActivityResult(int req, int res, android.content.Intent data) {}
  public void addContentView(android.view.View v, android.view.ViewGroup.LayoutParams p) {} public void runOnUiThread(Runnable r) {} public boolean isFinishing() { return false; }
  public void startActivityForResult(android.content.Intent i, int r) {} public void setContentView(android.view.View v) {} public boolean isDestroyed() { return false; } public void recreate() {} public android.view.Window getWindow() { return null; } }

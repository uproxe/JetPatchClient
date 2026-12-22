package android.content.pm;
public class PackageInstaller {
  public static final int STATUS_PENDING_USER_ACTION = -1; public static final int STATUS_SUCCESS = 0; public static final int STATUS_FAILURE = 1; public static final int STATUS_FAILURE_ABORTED = 3;
  public int createSession(SessionParams p) throws java.io.IOException { return 0; } public Session openSession(int id) throws java.io.IOException { return null; }
  public static class SessionParams { public static final int MODE_FULL_INSTALL = 1; public SessionParams(int mode) {} public void setAppPackageName(String n) {} public void setSize(long s) {} }
  public static class Session implements java.io.Closeable { public java.io.OutputStream openWrite(String n, long o, long l) throws java.io.IOException { return null; }
    public void fsync(java.io.OutputStream o) throws java.io.IOException {} public void commit(android.content.IntentSender s) {} public void close() {} }
}

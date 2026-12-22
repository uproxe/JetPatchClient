package android.content;
public class Intent { public static final int FLAG_GRANT_READ_URI_PERMISSION = 1; public static final int FLAG_GRANT_WRITE_URI_PERMISSION = 2;
  public static final int FLAG_GRANT_PERSISTABLE_URI_PERMISSION = 64; public static final int FLAG_GRANT_PREFIX_URI_PERMISSION = 128;
  public static final int FLAG_ACTIVITY_NEW_TASK = 0x10000000; public Intent() {} public Intent(String action) {} public Intent setClassName(String pkg, String cls) { return this; } public String getAction() { return null; } public Intent addFlags(int f) { return this; }
  public android.net.Uri getData() { return null; } public int getFlags() { return 0; }  public Intent putExtra(String n, android.os.Parcelable v) { return this; } }

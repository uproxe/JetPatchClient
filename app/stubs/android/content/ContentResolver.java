package android.content;
public abstract class ContentResolver {
  public final void registerContentObserver(android.net.Uri u, boolean d, android.database.ContentObserver o) {}
  public void takePersistableUriPermission(android.net.Uri u, int f) {}
  public final android.os.ParcelFileDescriptor openFileDescriptor(android.net.Uri u, String m) throws java.io.FileNotFoundException { return null; }
  public final android.database.Cursor query(android.net.Uri u, String[] proj, String sel, String[] args, String order) { return null; }
}

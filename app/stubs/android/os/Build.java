package android.os;
public class Build { private static String s() { return ""; } private static int n() { return 0; }
  public static final String FINGERPRINT = s(); public static final String MODEL = s(); public static final String DISPLAY = s(); public static final String MANUFACTURER = s();
  public static class VERSION { public static final String INCREMENTAL = s(); public static final String RELEASE = s(); public static final int SDK_INT = n(); } }

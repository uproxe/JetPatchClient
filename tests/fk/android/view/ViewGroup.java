package android.view;
public abstract class ViewGroup extends View { public final java.util.List<View> children = new java.util.ArrayList<View>(); public ViewGroup(android.content.Context c) { super(c); }
  public void addView(View v, LayoutParams p) { children.add(v); } public void addView(View v) { children.add(v); }
  public static class LayoutParams { public static final int WRAP_CONTENT = -2; public static final int MATCH_PARENT = -1; public LayoutParams(int w, int h) {} }
  public static class MarginLayoutParams extends LayoutParams { public MarginLayoutParams(int w, int h) { super(w, h); } public void setMargins(int l, int t, int r, int b) {} } }

package android.view;
public class View { public static final int VISIBLE = 0; public static final int GONE = 8; public int visibility; public boolean enabled = true; public OnClickListener click; public View(android.content.Context c) {}
  public void setOnClickListener(OnClickListener l) { click = l; } public void setEnabled(boolean e) { enabled = e; } public void setBackground(android.graphics.drawable.Drawable d) {}
  public void setPadding(int l, int t, int r, int b) {} public void setVisibility(int v) { visibility = v; }
  public interface OnClickListener { void onClick(View v); } }

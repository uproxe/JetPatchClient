package android.view;
public class View { public static final int VISIBLE = 0; public static final int GONE = 8; public View(android.content.Context c) {}
  public void setOnClickListener(OnClickListener l) {} public void setEnabled(boolean e) {} public void setAlpha(float a) {} public void setBackground(android.graphics.drawable.Drawable d) {}
  public void setPadding(int l, int t, int r, int b) {} public void setVisibility(int v) {} public void setMinimumHeight(int h) {}
  public interface OnClickListener { void onClick(View v); }   public boolean performClick() { return false; }
 public boolean isShown() { return false; } }

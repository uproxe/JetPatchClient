package android.widget;
public class TextView extends android.view.View { private CharSequence text = ""; public CharSequence getText() { return text; } public TextView(android.content.Context c) { super(c); }
  public final void setText(CharSequence t) { text = t; } public void setAllCaps(boolean b) {} public void setTextSize(int u, float s) {} public void setTextColor(int c) {} public void setLineSpacing(float a, float m) {} }

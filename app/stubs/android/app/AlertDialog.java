package android.app;
public class AlertDialog { public static class Builder { public Builder(android.content.Context c) {} public Builder(android.content.Context c, int theme) {}
  public Builder setTitle(CharSequence t) { return this; } public Builder setMessage(CharSequence m) { return this; }
  public Builder setSingleChoiceItems(CharSequence[] items, int checked, android.content.DialogInterface.OnClickListener l) { return this; }
  public Builder setPositiveButton(CharSequence t, android.content.DialogInterface.OnClickListener l) { return this; } public Builder setNegativeButton(CharSequence t, android.content.DialogInterface.OnClickListener l) { return this; }
  public AlertDialog show() { return null; } } public boolean isShowing() { return false; } }

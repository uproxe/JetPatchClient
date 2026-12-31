package android.app.job;
public class JobInfo { public static final int NETWORK_TYPE_ANY = 1;
  public static final class Builder { public Builder(int id, android.content.ComponentName c) {} public Builder setRequiredNetworkType(int t) { return this; }
    public Builder setMinimumLatency(long ms) { return this; } public Builder setOverrideDeadline(long ms) { return this; } public Builder setPersisted(boolean p) { return this; }
    public JobInfo build() { return null; } } }

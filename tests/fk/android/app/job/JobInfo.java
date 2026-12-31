package android.app.job;
public class JobInfo { public static final int NETWORK_TYPE_ANY = 1; public final int id; public final long latency; public final boolean network;
  JobInfo(int id, long latency, boolean network) { this.id = id; this.latency = latency; this.network = network; }
  public static final class Builder { final int id; long latency; boolean net;
    public Builder(int id, android.content.ComponentName c) { this.id = id; } public Builder setRequiredNetworkType(int t) { net = true; return this; }
    public Builder setMinimumLatency(long ms) { latency = ms; return this; } public Builder setOverrideDeadline(long ms) { return this; } public Builder setPersisted(boolean p) { return this; }
    public JobInfo build() { return new JobInfo(id, latency, net); } } }

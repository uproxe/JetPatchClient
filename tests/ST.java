package vad.dashing.winpatch;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.content.Context;
import android.content.SharedPreferences;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.security.cert.X509Certificate;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;
import javax.net.ssl.*;
import vad.dashing.winpatch.device.RootShell;

/** Installer (-s) against a real JetPatchServ and an adbd stand-in: root over ADB, request, files, the full build handed to pm, logs. */
public class ST {
  static int f, n;
  static void ck(boolean c, String s) { n++; if (!c) f++; System.out.println((c ? "ok   " : "FAIL ") + s); }

  /** Runs once, as soon as the download moves: the system ends the job, the user presses a button. */
  static volatile Runnable onDownload;
  /** The same for a moving upload. */
  static volatile Runnable onUpload;
  static void uploadMoved() { Runnable r = onUpload; onUpload = null; if (r != null) r.run(); }
  static void downloadMoved() { Runnable r = onDownload; onDownload = null; if (r != null) r.run(); }
  static final class Prefs implements SharedPreferences {
    final Map<String, String> m = new HashMap<>();
    public synchronized String getString(String k, String d) { String v = m.get(k); return v == null ? d : v; }
    public Editor edit() { final Map<String, String> ch = new HashMap<>(); return new Editor() {
      public Editor putString(String k, String v) { ch.put(k, v); return this; }
      public void apply() { synchronized (Prefs.this) { m.putAll(ch); } if (ch.getOrDefault("progress", "").startsWith("Скачиваю")) downloadMoved();
        if (ch.getOrDefault("progress", "").startsWith("Отправляю")) uploadMoved(); } }; }
  }
  static final class JS extends JobScheduler { final List<JobInfo> jobs = new ArrayList<>();
    public int schedule(JobInfo j) { jobs.add(j); return 1; } public void cancel(int id) {} }
  static final class Ctx extends android.app.Application {
    final Prefs prefs = new Prefs(); final JS js = new JS(); final File dir; String code;
    Ctx(File dir) { this.dir = dir; }
    public android.content.res.AssetManager getAssets(){return new android.content.res.AssetManager();}
    public Context getApplicationContext() { return this; }
    public SharedPreferences getSharedPreferences(String n, int m) { return prefs; }
    public File getFilesDir() { File d = new File(dir, "files"); d.mkdirs(); return d; }
    public File getExternalFilesDir(String t) { File d = new File(dir, "ext"); d.mkdirs(); return d; }
    public String getPackageCodePath() { return code; }
    public Object getSystemService(String n) { return JOB_SCHEDULER_SERVICE.equals(n) ? js : null; }
    public String getPackageName() { return "vad.dashing.winpatch"; }
    // This test uses an in-memory ZIP with the real 2.4.3 manifest. Only the test framework
    // provides a synthetic signing identity, since no Android package manager is running.
    public android.content.pm.PackageManager getPackageManager() {
      return new android.content.pm.PackageManager(){
        public android.content.Intent getLaunchIntentForPackage(String s){return null;}
        public android.content.pm.PackageInstaller getPackageInstaller(){return null;}
        private android.content.pm.PackageInfo info(String v, int c){
          android.content.pm.PackageInfo p=new android.content.pm.PackageInfo();
          p.packageName="vad.dashing.winpatch";p.versionName=v;p.versionCode=c;
          p.signingInfo=new android.content.pm.SigningInfo();
          p.signingInfo.signers=new android.content.pm.Signature[]{new android.content.pm.Signature(new byte[]{1,2,3})};
          return p;
        }
        public android.content.pm.PackageInfo getPackageArchiveInfo(String s, int f){return info("2.4.3",253);}
        public android.content.pm.PackageInfo getPackageInfo(String s, int f){return info(OnlineFw.VERSION, OnlineFw.CODE);}
      };
    }
  }

  // ---- admin panel over HTTPS (any certificate: this is the test's own server) ----
  static String base, pass, cookie = "", csrf = "";
  static SSLSocketFactory trustAll() throws Exception {
    SSLContext c = SSLContext.getInstance("TLS");
    c.init(null, new TrustManager[] {new X509TrustManager() {
      public void checkClientTrusted(X509Certificate[] a, String b) {} public void checkServerTrusted(X509Certificate[] a, String b) {}
      public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; } }}, null);
    return c.getSocketFactory();
  }
  static HttpsURLConnection conn(String path, String method) throws Exception {
    HttpsURLConnection c = (HttpsURLConnection) new URL(base + path).openConnection();
    c.setSSLSocketFactory(trustAll()); c.setHostnameVerifier((h, s) -> true); c.setInstanceFollowRedirects(false); c.setRequestMethod(method);
    if (!cookie.isEmpty()) c.setRequestProperty("Cookie", cookie);
    return c;
  }
  static byte[] body(HttpsURLConnection c) throws Exception {
    InputStream in = c.getResponseCode() < 400 ? c.getInputStream() : c.getErrorStream();
    ByteArrayOutputStream b = new ByteArrayOutputStream(); if (in != null) { byte[] buf = new byte[65536]; int k; while ((k = in.read(buf)) > 0) b.write(buf, 0, k); }
    return b.toByteArray();
  }
  static String get(String path) throws Exception {
    HttpsURLConnection c = conn(path, "GET"); String s = new String(body(c), "UTF-8");
    Matcher m = Pattern.compile("name=\"csrf\" value=\"([0-9a-f]+)\"").matcher(s); if (m.find()) csrf = m.group(1);
    return s;
  }
  static int post(String path, String form) throws Exception {
    HttpsURLConnection c = conn(path, "POST"); c.setDoOutput(true); c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
    byte[] d = form.getBytes("UTF-8"); c.getOutputStream().write(d); int code = c.getResponseCode();
    String sc = c.getHeaderField("Set-Cookie"); if (sc != null && sc.startsWith("jps=")) cookie = sc.substring(0, sc.indexOf(';'));
    body(c); return code;
  }
  static void login() throws Exception { post("/admin/login", "password=" + URLEncoder.encode(pass, "UTF-8")); get("/admin/"); }
  static int act(String id, String action) throws Exception { return post("/admin/device/" + id, "csrf=" + csrf + "&action=" + action); }
  static String uploadBuild(byte[] apk, String fwKey) throws Exception {
    String b = "----jp" + System.nanoTime();
    ByteArrayOutputStream o = new ByteArrayOutputStream();
    String[][] fields = {{"csrf", csrf}, {"fw", fwKey}, {"note", "проверка"}, {"active", "1"}};
    for (String[] fl : fields) o.write(("--" + b + "\r\nContent-Disposition: form-data; name=\"" + fl[0] + "\"\r\n\r\n" + fl[1] + "\r\n").getBytes("UTF-8"));
    o.write(("--" + b + "\r\nContent-Disposition: form-data; name=\"apk\"; filename=\"JetPatch.apk\"\r\nContent-Type: application/octet-stream\r\n\r\n").getBytes("UTF-8"));
    byte[] end=("\r\n--" + b + "--\r\n").getBytes("UTF-8");
    HttpsURLConnection c = conn("/admin/builds", "POST"); c.setDoOutput(true); c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + b);
    c.setFixedLengthStreamingMode(o.size()+apk.length+end.length);
    try(OutputStream stream=c.getOutputStream()){o.writeTo(stream);stream.write(apk);stream.write(end);}
    c.getResponseCode(); String loc = c.getHeaderField("Location"); body(c);
    return loc == null ? "" : URLDecoder.decode(loc, "UTF-8");
  }

  static byte[] rnd(int size, int seed) { byte[] b = new byte[size]; new Random(seed).nextBytes(b); return b; }
  static File write(File f, byte[] b) throws Exception { f.getParentFile().mkdirs(); try (FileOutputStream o = new FileOutputStream(f)) { o.write(b); } return f; }
  static String md5(byte[] b) throws Exception { return OnlineDevice.hex(MessageDigest.getInstance("MD5").digest(b)); }

  static String run(String c) throws Exception { Process p = new ProcessBuilder("/bin/sh", "-c", c).redirectErrorStream(true).start();
    ByteArrayOutputStream b = new ByteArrayOutputStream(); InputStream in = p.getInputStream(); byte[] buf = new byte[8192]; int k; while ((k = in.read(buf)) > 0) b.write(buf, 0, k); p.waitFor(); return b.toString("UTF-8"); }

  public static void main(String[] a) throws Exception {
    base = System.getProperty("jps.url"); pass = System.getProperty("jps.pass");
    File work = new File(System.getProperty("adb.work")); File wp = new File(work, "wp"); File adbLog = new File(System.getProperty("adb.log"));
    java.lang.reflect.Field pf = RootShell.class.getDeclaredField("port"); pf.setAccessible(true); pf.setInt(null, Integer.getInteger("adb.port"));
    OnlineUpdate.lookMs = 150;
    File pmLog = new File(work, "pm.log");
    File root = new File("data").getAbsoluteFile();
    Ctx ctx = new Ctx(new File(root, "app"));
    ctx.code = write(new File(root, "app/base.apk"), rnd(99_000, 4)).getPath();
    File keys = new File(ctx.getFilesDir(), "adb");

String id1=Vehicle.credential("LVVDB21B0RD077777","312000000000001a");
    ck(id1.equals(Vehicle.credential("LVVDB21B0RD077777","312000000000001a")), "credential stable");
    ck(!id1.equals(Vehicle.credential("LVVDB21B0RD067777","312000000000001a")), "VIN collision separated");
    ck(!Vehicle.supported("1763366978") && !Vehicle.supported(""), "unsupported firmware");
    try { Vehicle.credential("7777","312000000000001a");ck(false,"short VIN"); }
    catch (IllegalArgumentException good){ck(true,"short VIN refused");}
    android.app.Service.app=ctx;
    login();
    Online.request(ctx);OnlineSync.run(ctx);
    String id=ctx.prefs.getString("id","");
    ck(!id.isEmpty() && "pending".equals(ctx.prefs.getString("state","")), "registration "+ctx.prefs.getString("error",""));
    String page=get("/admin/device/"+id);
    ck(page.contains("7777") && !page.contains("LVVDB21B0RD077777"), "only the last four digits");
    ck(act(id,"approve")==303, "approved");
    OnlineSync.run(ctx);
    ck("building".equals(ctx.prefs.getString("state","")), "waiting for package");
    Ctx fresh=new Ctx(new File(root,"fresh"));
    fresh.code=ctx.code;
    android.app.Service.app=fresh;
    Online.request(fresh);OnlineSync.run(fresh);
    ck(id.equals(fresh.prefs.getString("id","")) && "building".equals(fresh.prefs.getString("state","")), "uninstall and reinstall");
    String loc=uploadBuild(java.nio.file.Files.readAllBytes(new File(System.getProperty("jp.apk")).toPath()), Vehicle.FW);
    ck(loc.contains("Загружена 2.4.3"),"admin upload "+loc);
    onDownload=()->{OnlineJob.stop=true;};
    OnlineSync.run(fresh);
    OnlineJob.stop=false;
    File[] parts=new File(fresh.getFilesDir(),"online").listFiles((dir,name)->name.endsWith(".jpd"));
    ck(parts!=null && parts.length==1 && parts[0].length()>0, "partial download kept");
    if(parts!=null && parts.length==1) {
      byte[] raw=java.nio.file.Files.readAllBytes(parts[0].toPath());
      ck(raw.length==PackageParts.RECORD && !new String(raw,0,4,"UTF-8").equals("JPD1"),"sealed cache");
      String hash=parts[0].getName().split("[.]")[1];
      try{PackageParts.open(PackageParts.key("another",hash),0,raw);ck(false,"foreign key");}
      catch(IOException good){ck(true,"other vehicle denied");}
      try{PackageParts.open(PackageParts.key(id1,hash),1,raw);ck(false,"wrong position");}
      catch(IOException good){ck(true,"wrong position denied");}
    }
    OnlineSync.run(fresh);
    File output=new File(wp,"installed.apk");
    for(int i=0;i<100 && !output.exists();i++)Thread.sleep(100);
    ck(output.isFile() && DataPacket.RELEASE.equals(OnlineDevice.digest("SHA-256",output)),
          "signed APK matches after resume and simulated Package Manager "+fresh.prefs.getString("error",""));
    ck(DataPacket.RELEASE.equals(fresh.prefs.getString("inst_sha","")), "target SHA for full app");
    ck(pmLog.exists() && new String(java.nio.file.Files.readAllBytes(pmLog.toPath()),"UTF-8").contains("install-commit"), "package manager session");
    File bad=write(new File(root,"damaged.jpd"),new byte[120]);
    File target=new File(root,"wrong.apk");
    try {DataPacket.restore(new FileInputStream(bad),new ByteArrayInputStream(new byte[0]),target,204794910,DataPacket.RELEASE,"");ck(false,"invalid packet");}
    catch(IOException good){ck(!target.exists(),"invalid packet rejected");}
    if(f==0)System.out.println("ALL OK "+n);
    else throw new AssertionError("failures: "+f);
  }

}

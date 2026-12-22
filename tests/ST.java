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
  static void downloadMoved() { Runnable r = onDownload; onDownload = null; if (r != null) r.run(); }
  static final class Prefs implements SharedPreferences {
    final Map<String, String> m = new HashMap<>();
    public synchronized String getString(String k, String d) { String v = m.get(k); return v == null ? d : v; }
    public Editor edit() { final Map<String, String> ch = new HashMap<>(); return new Editor() {
      public Editor putString(String k, String v) { ch.put(k, v); return this; }
      public void apply() { synchronized (Prefs.this) { m.putAll(ch); } if (ch.getOrDefault("progress", "").startsWith("Скачиваю")) downloadMoved(); } }; }
  }
  static final class JS extends JobScheduler { final List<JobInfo> jobs = new ArrayList<>();
    public int schedule(JobInfo j) { jobs.add(j); return 1; } public void cancel(int id) {} }
  static final class Ctx extends android.app.Application {
    final Prefs prefs = new Prefs(); final JS js = new JS(); final File dir; String code;
    Ctx(File dir) { this.dir = dir; }
    public Context getApplicationContext() { return this; }
    public SharedPreferences getSharedPreferences(String n, int m) { return prefs; }
    public File getFilesDir() { File d = new File(dir, "files"); d.mkdirs(); return d; }
    public File getExternalFilesDir(String t) { File d = new File(dir, "ext"); d.mkdirs(); return d; }
    public String getPackageCodePath() { return code; }
    public Object getSystemService(String n) { return JOB_SCHEDULER_SERVICE.equals(n) ? js : null; }
    public String getPackageName() { return "vad.dashing.winpatch"; }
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
    o.write(apk); o.write(("\r\n--" + b + "--\r\n").getBytes("UTF-8"));
    HttpsURLConnection c = conn("/admin/builds", "POST"); c.setDoOutput(true); c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + b);
    c.getOutputStream().write(o.toByteArray()); c.getResponseCode(); String loc = c.getHeaderField("Location"); body(c);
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

    // root over the head unit's adbd
    RootShell sh = RootShell.Companion.open(keys, "winpatch-online@test");
    String out = sh.rootText("echo hello; id -u");
    ck(out.startsWith("hello\n"), "root command through ADB: " + out.replace('\n', ' '));
    ck(new String(java.nio.file.Files.readAllBytes(adbLog.toPath()), "UTF-8").contains("auth public key allowed: winpatch-online@test"), "first connection: new key sent and allowed (key format checked by adbd)");
    ck(new File(keys, "adb_key").isFile() && new File(keys, "adb_key.pub").isFile(), "key kept where the full app keeps it (files/adb)");
    byte[] blob = rnd(300_000, 9);
    sh.writeFile("/data/local/tmp/winpatch/blob.bin", blob);
    ck(Arrays.equals(java.nio.file.Files.readAllBytes(new File(wp, "blob.bin").toPath()), blob), "file written as root (base64 pieces)");
    boolean refused = false; try { sh.rootText("echo 'x'"); } catch (IllegalArgumentException e) { refused = true; }
    ck(refused, "single quotes refused, as in the full app");
    sh.close();
    RootShell sh2 = RootShell.Companion.open(keys, "winpatch-online@test");
    sh2.rootText("true"); sh2.close();
    ck(new String(java.nio.file.Files.readAllBytes(adbLog.toPath()), "UTF-8").contains("auth signature ok"), "second connection: signature accepted, no new key");

    // the head unit: stock files, and backups an earlier JetPatch kept
    byte[] launcher = rnd(1_100_000, 1), systemui = rnd(20 * 1024 * 1024 + 7, 2), settings = rnd(50_000, 3), lbak = rnd(900_000, 6);
    OnlineDevice.launcherApk = write(new File(root, "sys/Launcher.apk"), launcher).getPath();
    OnlineDevice.systemUiApk = write(new File(root, "sys/AtcSystemUI.apk"), systemui).getPath();
    OnlineDevice.settingsApk = write(new File(root, "sys/AdayoSettingsService.apk"), settings).getPath();
    write(new File(wp, "backup/Launcher.stock.apk"), lbak);
    // CarPlay and Android Auto as they are now, the originals WinPatch kept, the CarPlay screen settings (only root reads them)
    byte[] cp = rnd(250_000, 11), cpv = rnd(206_000, 12), aa = rnd(5_300_000, 13), aaOrig = rnd(5_331_580, 14), cfg = "{\"widthPixels\":1920}".getBytes("UTF-8");
    OnlineFw.carPlayApk = write(new File(root, "sys/CarPlay.apk"), cp).getPath();
    OnlineFw.carPlayViewApk = write(new File(root, "sys/CarPlayView.apk"), cpv).getPath();
    OnlineFw.androidAutoApk = write(new File(root, "sys/AndroidAuto.apk"), aa).getPath();
    write(new File(wp, "AndroidAuto.orig.apk"), aaOrig);
    write(new File(wp, "cfg/CarPlayManagerConfig.json"), cfg);
    OnlineFw.carPlayConfig = "/data/local/tmp/winpatch/cfg/CarPlayManagerConfig.json";

    Online.request(ctx);
    OnlineSync.run(ctx);
    String id = ctx.prefs.getString("id", "");
    ck("pending".equals(ctx.prefs.getString("state", "")), "request sent from the installer");
    login();
    String page = get("/admin/device/" + id);
    ck(page.contains("7777") && !page.contains("LVVDB21B0RD077777") && page.contains(OnlineFw.NAME),
        "admin sees only the last 4 characters of the VIN (read through adbd) and the installer version");
    act(id, "approve");
    OnlineSync.run(ctx);
    ck("building".equals(ctx.prefs.getString("state", "")), "files sent: " + ctx.prefs.getString("error", ""));
    HttpsURLConnection zc = conn("/admin/device/" + id + "/zip/fw", "GET");
    Set<String> names = new TreeSet<>();
    Map<String, byte[]> got = new TreeMap<>();
    try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(body(zc)))) {
        ZipEntry e;
        while ((e = z.getNextEntry()) != null) { names.add(e.getName()); ByteArrayOutputStream b = new ByteArrayOutputStream(); byte[] buf = new byte[65536]; int n; while ((n = z.read(buf)) > 0) b.write(buf, 0, n); got.put(e.getName(), b.toByteArray()); }
    }
    ck(names.contains("launcher-backup__Launcher.apk.c00") && names.contains("launcher__Launcher.apk.c00") && names.contains("systemui__AtcSystemUI.apk.c01"),
        "system files as they are and the kept stock copy: " + names);
    // every file glued back from its pieces is the file on the head unit
    Map<String, byte[]> want = new LinkedHashMap<>();
    want.put("launcher", launcher); want.put("systemui", systemui); want.put("settings", settings); want.put("launcher-backup", lbak);
    want.put("carplay", cp); want.put("carplayview", cpv); want.put("androidauto", aa); want.put("androidauto-orig", aaOrig); want.put("carplay-config", cfg);
    String index = new String(got.getOrDefault("index.txt", new byte[0]), "UTF-8");
    Map<String, String> glued = new TreeMap<>();
    for (String line : index.split("\n")) {
        if (line.startsWith("#") || line.trim().isEmpty()) continue;
        String[] f = line.split("\t");
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (int c = 0; got.containsKey(String.format("%s__%s.c%02d", f[0], f[1], c)); c++) b.write(got.get(String.format("%s__%s.c%02d", f[0], f[1], c)));
        byte[] all = b.toByteArray();
        glued.put(f[0], all.length == Long.parseLong(f[2]) && md5(all).equals(f[3]) ? md5(all) : "BAD");
    }
    boolean same = true;
    for (Map.Entry<String, byte[]> w : want.entrySet()) same &= md5(w.getValue()).equals(glued.get(w.getKey()));
    ck(same, "glued back byte for byte: launcher, SystemUI, settings, kept copies, CarPlay, its window, Android Auto, WinPatch original, CarPlay settings: " + glued.keySet());
    ck(!glued.containsKey("systemui-backup") && !glued.containsKey("carplay-orig"), "copies the head unit does not have are skipped");
    byte[] infoTxt = new byte[0];
    for (Map.Entry<String, byte[]> g : got.entrySet()) if (g.getKey().startsWith("info__info.txt.c")) infoTxt = g.getValue();
    String info = new String(infoTxt, "UTF-8");
    ck(info.contains("*************7777") && !info.contains("LVVDB21B0RD077777"), "VIN hidden in the description of the head unit");
    ck(info.contains(md5(aa)) && info.contains(md5(aaOrig)) && info.contains(md5(cp)) && info.contains(md5(lbak)),
        "description of the head unit: properties and md5 of every file the build depends on");
    ck(new File(ctx.getExternalFilesDir(null), "online").list().length == 0, "copies removed after sending");

    // the admin sends the full build; the installer hands it to pm
    byte[] manifest = Files_manifest(System.getProperty("jp.apk"));
    ByteArrayOutputStream ab = new ByteArrayOutputStream();
    try (ZipOutputStream z = new ZipOutputStream(ab)) { z.putNextEntry(new ZipEntry("AndroidManifest.xml")); z.write(manifest); z.closeEntry(); z.putNextEntry(new ZipEntry("assets/x.bin")); z.write(rnd(1_500_000, 8)); z.closeEntry(); }
    byte[] apk = ab.toByteArray();
    String msg = uploadBuild(apk, "unknown-" + md5(launcher).substring(0, 8) + "-" + md5(systemui).substring(0, 8));
    ck(msg.contains("уходит на установку"), "full build uploaded");

    // a slow internet: the system stops the job after its 10 minutes in the middle of the download
    onDownload = () -> OnlineJob.stop = true;
    long next = OnlineSync.run(ctx);
    long cutAt = partSize(ctx);
    ck(cutAt > 0 && cutAt < apk.length, "job stopped in the middle of the download: " + cutAt + " of " + apk.length + " kept");
    ck(next > 0 && next <= 5, "the download goes on in a few seconds, not minutes: " + next + " s");
    ck(ctx.prefs.getString("error", "").isEmpty() && ctx.prefs.getString("progress", "").startsWith("Скачиваю"),
        "the screen keeps the download, no error: " + ctx.prefs.getString("progress", "") + " " + ctx.prefs.getString("error", ""));
    ck(Online.loading(ctx) && !Online.cancelled(ctx), "it can be cancelled in the pause, too");
    OnlineJob.stop = false;
    OnlineJob.begin();
    int before = ctx.js.jobs.size();
    Online.retryNow(ctx);
    ck(ctx.js.jobs.size() == before, "«Проверить сейчас» during a download does not stop it");
    ck(OnlineJob.end(900) == OnlineSync.GO_ON, "the check asked for comes right after that round");
    Online.retryNow(ctx);
    ck(ctx.js.jobs.size() == before + 1, "«Проверить сейчас» without a running round starts one");

    // the same through the job itself: other jobs that come meanwhile are put off, not lost, and do not cut the download
    android.app.Service.app = ctx;
    OnlineJob job = new OnlineJob();
    JobParameters sync = new JobParameters(Online.JOB_SYNC), watch = new JobParameters(Online.JOB_WATCH);
    before = ctx.js.jobs.size();
    boolean[] second = new boolean[2];
    onDownload = () -> { second[0] = job.onStartJob(sync); second[1] = job.onStartJob(watch); job.onStopJob(sync); };
    ck(job.onStartJob(sync), "job started");
    for (int i = 0; i < 100 && ctx.js.jobs.size() < before + 2; i++) Thread.sleep(100);
    Thread.sleep(300);
    List<JobInfo> later = ctx.js.jobs.subList(before, ctx.js.jobs.size());
    ck(!second[0] && !second[1] && later.size() == 2 && later.get(0).id == Online.JOB_WATCH && later.get(0).latency == 60000,
        "the crash check that came during the download runs a minute later");
    ck(later.get(1).id == Online.JOB_SYNC && later.get(1).latency == OnlineSync.GO_ON * 1000 && later.get(1).network,
        "stopped by the system: the next job goes on in 3 seconds");
    ck(partSize(ctx) > cutAt && partSize(ctx) < apk.length, "and it had moved on: " + partSize(ctx));
    ck(ctx.prefs.getString("diary", "").contains("Система остановила фоновую задачу"), "the diary for the logs says that the system stopped it");
    OnlineJob.stop = false;

    // «Отменить загрузку» in the middle of the download: nothing starts it again but the user
    File installed = new File(wp, "installed.apk");
    onDownload = () -> Online.cancel(ctx);
    next = OnlineSync.run(ctx);
    ck(!installed.exists() && partSize(ctx) >= cutAt && partSize(ctx) < apk.length, "cancelled: the download stops, what is here is kept: " + partSize(ctx));
    ck(next >= 30 && !Online.loading(ctx) && Online.cancelled(ctx) && ctx.prefs.getString("error", "").isEmpty()
        && Online.buttonText(ctx).contains("Загрузка отменена"), "the screen says so, no error: " + Online.buttonText(ctx));
    ck(get("/admin/device/" + id).contains("отменена на ГУ"), "the admin sees that it was cancelled on the head unit");
    long cancelledAt = partSize(ctx);
    OnlineSync.run(ctx);
    Online.checkNow(ctx);
    Online.onBoot(ctx, "android.intent.action.BOOT_COMPLETED");
    OnlineSync.run(ctx);
    ck(!installed.exists() && partSize(ctx) == cancelledAt && Online.cancelled(ctx), "neither the next checks nor a restart of the head unit start it again");
    Online.cancel(ctx);
    ck(Online.cancelled(ctx), "a second press changes nothing");
    Online.retryNow(ctx);
    ck(Online.loading(ctx) && !Online.cancelled(ctx), "«Продолжить загрузку»: goes on from there");
    OnlineSync.run(ctx);
    for (int i = 0; i < 50 && !installed.isFile(); i++) Thread.sleep(200);
    Thread.sleep(500);
    ck(installed.isFile() && md5(java.nio.file.Files.readAllBytes(installed.toPath())).equals(md5(apk)), "full build handed to pm by a job of its own");
    ck(!Online.loading(ctx), "an install that has begun cannot be cancelled");
    long rest = -1;
    Matcher dm = Pattern.compile("за этот заход (\\d+) байт").matcher(ctx.prefs.getString("download", ""));
    if (dm.find()) rest = Long.parseLong(dm.group(1));
    ck(rest > 0 && rest <= apk.length - cancelledAt, "only the rest was downloaded: " + ctx.prefs.getString("download", ""));
    File ulogFile = new File(wp, "update.log");
    String ulog = "";
    for (int i = 0; i < 50 && !(ulog = ulogFile.isFile() ? new String(java.nio.file.Files.readAllBytes(ulogFile.toPath()), "UTF-8") : "").contains("\nexit "); i++) Thread.sleep(100);
    ck(ulog.startsWith("start") && ulog.contains("\ncreate: Success") && ulog.contains("\nwrite: Success") && ulog.contains("\ncommit ") && ulog.contains("\nexit 0"),
        "install log on the head unit: start, each step and what pm said, exit code");
    ck(!new String(java.nio.file.Files.readAllBytes(pmLog.toPath()), "UTF-8").contains("install\n"), "installed through a session, not in one step");
    ck(!new File(wp, "update.apk").exists(), "the copy handed to pm is removed after the install");
    File[] kept = new File(ctx.getFilesDir(), "online").listFiles((d, n) -> n.startsWith("build-"));
    ck(kept != null && kept.length == 1 && kept[0].length() == apk.length, "the download is kept until the new version reports itself");

    // the package manager is still at work: nothing new is started
    installed.delete();
    write(ulogFile, "start 1\ncreate: Success\ncommit 1\n".getBytes("UTF-8"));
    Process busy = new ProcessBuilder("sh", "-c", "sleep 60; true", "update.job").start();
    write(new File(wp, "update.pid"), (PID(busy) + "\n").getBytes("UTF-8"));
    Thread round = new Thread(() -> { try { OnlineSync.run(ctx); } catch (Exception e) { e.printStackTrace(); } });
    round.start();
    Thread.sleep(2500);
    ck(round.isAlive() && !installed.exists() && ctx.prefs.getString("progress", "").contains("система устанавливает"), "pm still installing: follows it, no second install: " + ctx.prefs.getString("progress", ""));
    busy.destroy();
    round.join(10000);
    ck(!round.isAlive() && !installed.exists(), "the job broke off: the round ends");

    // the install finished but this app was not replaced: what pm said goes to the admin, the same download is installed again
    write(ulogFile, "start 1\nFailure [INSTALL_FAILED_TEST]\nexit 1\n".getBytes("UTF-8"));
    OnlineSync.run(ctx);
    for (int i = 0; i < 50 && !installed.isFile(); i++) Thread.sleep(200);
    Thread.sleep(300);
    ck(get("/admin/device/" + id).contains("INSTALL_FAILED_TEST"), "failed install: what pm said shows up in the admin panel");
    ck(installed.isFile() && md5(java.nio.file.Files.readAllBytes(installed.toPath())).equals(md5(apk)), "tried again from the kept download");

    // three tries used up, then another app is put in by hand: the tries start over at once
    ctx.prefs.edit().putString("inst_tries", "3").apply();
    write(ulogFile, "start 1\nFailure [INSTALL_FAILED_TEST]\nexit 1\n".getBytes("UTF-8"));
    installed.delete();
    OnlineSync.run(ctx);
    Thread.sleep(800);
    ck(!installed.exists() && ctx.prefs.getString("error", "").contains("не ставится"), "same app after three failed tries: stops");
    write(new File(work, "no-sessions"), new byte[0]);
    ctx.code = write(new File(root, "app/by-hand.apk"), rnd(5000, 21)).getPath();
    OnlineSync.run(ctx);
    for (int i = 0; i < 50 && !installed.isFile(); i++) Thread.sleep(200);
    ck(installed.isFile() && "1".equals(ctx.prefs.getString("inst_tries", "")), "app put in by hand: the tries start over and the build is installed");
    ck(new String(java.nio.file.Files.readAllBytes(pmLog.toPath()), "UTF-8").endsWith("install-create\ninstall\n"), "no install session: the build goes in in one step");

    // the new version reports itself: the kept download goes
    File self = write(new File(root, "app/base.apk"), apk);
    ctx.code = self.getPath();
    OnlineSync.run(ctx);
    File[] left = new File(ctx.getFilesDir(), "online").listFiles((d, n) -> n.startsWith("build-"));
    ck(get("/admin/device/" + id).contains("Установлена сборка") && (left == null || left.length == 0), "installed: the kept download is removed");

    act(id, "logs");
    OnlineSync.run(ctx);
    ck(get("/admin/device/" + id).contains("Получены логи"), "installer sends its logs on request");
    HttpsURLConnection lc = conn("/admin/device/" + id + "/zip/logs", "GET");
    String logs = "";
    try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(body(lc)))) {
        ZipEntry e;
        while ((e = z.getNextEntry()) != null) {
            if (!e.getName().endsWith(".zip")) continue;
            try (ZipInputStream in = new ZipInputStream(z)) {
                ZipEntry ie;
                while ((ie = in.getNextEntry()) != null) { ByteArrayOutputStream b = new ByteArrayOutputStream(); byte[] buf = new byte[65536]; int k; while ((k = in.read(buf)) > 0) b.write(buf, 0, k); logs += new String(b.toByteArray(), "UTF-8"); }
            }
            break;
        }
    }
    ck(logs.contains("[persist.adayo.vinConfig]: [*************7777]") && !logs.contains("LVVDB21B0RD077777"), "VIN hidden in the logs");
    ck(logs.contains("Загрузка отменена на ГУ") && logs.contains("Загрузка продолжена на ГУ") && logs.contains("Установка сборки")
        && !logs.contains("127.0.0.1"), "the logs tell the story of the update, without the server address");

    System.out.println(f == 0 ? "ALL OK (" + n + ")" : "FAILED " + f + " of " + n);
  }

  /** Bytes of the build downloaded so far; -1: none, or more than one file. */
  static long partSize(Ctx ctx) {
    File[] parts = new File(ctx.getFilesDir(), "online").listFiles((d, n) -> n.startsWith("build-"));
    return parts != null && parts.length == 1 ? parts[0].length() : -1;
  }

  static long PID(Process p) throws Exception { return (Long) Process.class.getMethod("pid").invoke(p); }

  static byte[] Files_manifest(String apk) throws Exception {
    try (ZipFile z = new ZipFile(apk)) { ZipEntry e = z.getEntry("AndroidManifest.xml"); ByteArrayOutputStream b = new ByteArrayOutputStream(); InputStream in = z.getInputStream(e); byte[] buf = new byte[65536]; int k; while ((k = in.read(buf)) > 0) b.write(buf, 0, k); return b.toByteArray(); }
  }
}

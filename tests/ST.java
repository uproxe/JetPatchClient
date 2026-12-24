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
    RootShell sh = RootShell.Companion.open(keys, "jetpatch-online@test");
    String out = sh.rootText("echo hello; id -u");
    ck(out.startsWith("hello\n"), "root command through ADB: " + out.replace('\n', ' '));
    ck(new String(java.nio.file.Files.readAllBytes(adbLog.toPath()), "UTF-8").contains("auth public key allowed: jetpatch-online@test"), "first connection: new key sent and allowed (key format checked by adbd)");
    ck(new File(keys, "adb_key").isFile() && new File(keys, "adb_key.pub").isFile(), "key kept where the full app keeps it (files/adb)");
    byte[] blob = rnd(300_000, 9);
    sh.writeFile("/data/local/tmp/winpatch/blob.bin", blob);
    ck(Arrays.equals(java.nio.file.Files.readAllBytes(new File(wp, "blob.bin").toPath()), blob), "file written as root (base64 pieces)");
    boolean refused = false; try { sh.rootText("echo 'x'"); } catch (IllegalArgumentException e) { refused = true; }
    ck(refused, "single quotes refused, as in the full app");
    sh.close();
    RootShell sh2 = RootShell.Companion.open(keys, "jetpatch-online@test");
    sh2.rootText("true"); sh2.close();
    ck(new String(java.nio.file.Files.readAllBytes(adbLog.toPath()), "UTF-8").contains("auth signature ok"), "second connection: signature accepted, no new key");

    // the head unit: stock files, and backups an earlier JetPatch kept
    byte[] launcher = rnd(1_100_000, 1), systemui = rnd(20 * 1024 * 1024 + 7, 2), settings = rnd(50_000, 3), lbak = rnd(900_000, 6);
    OnlineDevice.launcherApk = write(new File(root, "sys/Launcher.apk"), launcher).getPath();
    OnlineDevice.systemUiApk = write(new File(root, "sys/AtcSystemUI.apk"), systemui).getPath();
    OnlineDevice.settingsApk = write(new File(root, "sys/AdayoSettingsService.apk"), settings).getPath();
    write(new File(wp, "backup/Launcher.stock.apk"), lbak);
    // CarPlay and Android Auto as they are now, the originals kept before they were patched, the CarPlay screen settings (only root reads them)
    byte[] cp = rnd(250_000, 11), cpv = rnd(206_000, 12), aa = rnd(5_300_000, 13), aaOrig = rnd(5_331_580, 14), cfg = "{\"widthPixels\":1920}".getBytes("UTF-8");
    OnlineFw.carPlayApk = write(new File(root, "sys/CarPlay.apk"), cp).getPath();
    OnlineFw.carPlayViewApk = write(new File(root, "sys/CarPlayView.apk"), cpv).getPath();
    OnlineFw.androidAutoApk = write(new File(root, "sys/AndroidAuto.apk"), aa).getPath();
    write(new File(wp, "AndroidAuto.orig.apk"), aaOrig);
    write(new File(wp, "cfg/CarPlayManagerConfig.json"), cfg);
    OnlineFw.carPlayConfig = "/data/local/tmp/winpatch/cfg/CarPlayManagerConfig.json";

    android.app.Service.app = ctx;
    String look = screen(false);
    ck(look.contains("Установщик JetPatch") && look.contains("○  Заявка\n") && look.contains("[Запросить установку]") && !look.contains("Заявка №") && !look.contains("[Отменить загрузку]"), "screen before the request: " + look.length());
    Online.request(ctx);
    ck(screen(false).contains("●  Отправляем заявку\n") && screen(false).contains("Отправляю заявку…") && !screen(false).contains("Установщик JetPatch"), "screen right after the button");
    OnlineSync.run(ctx);
    String id = ctx.prefs.getString("id", "");
    ck("pending".equals(ctx.prefs.getString("state", "")), "request sent from the installer");
    login();
    String page = get("/admin/device/" + id);
    ck(page.contains("7777") && !page.contains("LVVDB21B0RD077777") && page.contains(OnlineFw.NAME),
        "admin sees only the last 4 characters of the VIN (read through adbd) and the installer version");
    ck(Online.number(ctx.prefs).length() == 4 && page.contains("№ " + Online.number(ctx.prefs)) == newServer(), "the same number of the request on both screens: " + Online.number(ctx.prefs));
    ck(steps(ctx).equals("+Заявка отправлена|>Ждём разрешения|-Файлы магнитолы, если сборки ещё нет|-Сборка JetPatch под вашу прошивку|-Установка и перезагрузка"), "steps on the screen: " + steps(ctx));
    look = screen(false);
    ck(look.contains("Заявка № " + Online.number(ctx.prefs) + " · VIN") && look.contains("✓  Заявка отправлена\n●  Ждём разрешения\n○  ") && look.contains("Можно закрыть программу") && look.contains("[Проверить сейчас]"), "screen of a waiting request");
    int polls = ctx.js.jobs.size();
    screen(true);
    ck(ctx.js.jobs.size() == polls + 1 && ctx.js.jobs.get(polls).latency == 0, "the open screen asks for the answer at once, not in a minute");
    ctx.prefs.edit().putString("fails", "2").apply(); screen(true);
    ck(ctx.js.jobs.size() == polls + 1, "but not while the server does not answer: that has its own pauses");
    ctx.prefs.edit().putString("fails", "0").apply();
    // a rejected request can be sent again from the head unit
    act(id, "reject");
    OnlineSync.run(ctx);
    ck("rejected".equals(ctx.prefs.getString("state", "")) && steps(ctx).contains("xЗаявка отклонена") && screen(false).contains("[Отправить заявку ещё раз]"), "rejected: " + steps(ctx));
    Online.checkNow(ctx); OnlineSync.run(ctx);
    ck("rejected".equals(ctx.prefs.getString("state", "")), "it stays so until the button is pressed");
    Online.retryNow(ctx); OnlineSync.run(ctx);
    ck("pending".equals(ctx.prefs.getString("state", "")) && id.equals(ctx.prefs.getString("id", "")), "«Отправить заявку ещё раз»: the same head unit asks again");

    // files for the car colour and the dashcam: a patched one with its stock copy, a known one, a pattern, a copy of another, plain ones
    byte[] cset = rnd(3_000_000, 31), csetStock = rnd(2_900_000, 32), theme = rnd(700_000, 33), q7 = rnd(1_600_000, 34), avm = rnd(500_000, 35), so = rnd(90_000, 36);
    File vendor = new File(root, "vendor/avm");
    CarFiles.files = new String[][] {
        {write(new File(root, "sys/CarSetting.apk"), cset).getPath(), CarFiles.KEPT + "CarSetting.stock.apk"},
        {new File(root, "sys/theme").getPath() + "*/theme*.apk", ""},
        {write(new File(root, "sys/AdayoAVM.apk"), avm).getPath(), CarFiles.KEPT + "AdayoAVM.stock.apk"},
        {write(new File(vendor, "Q7.bin"), q7).getPath(), CarFiles.KEPT + "Q7.stock.bin"},
        {vendor.getPath() + "/*", ""},
        {write(new File(root, "sys/lib/libatcavm_jni.so"), so).getPath(), ""},
        {new File(root, "sys/lib").getPath() + "/libmissing.so", ""}};
    write(new File(root, "sys/theme0201/theme0201.apk"), theme);
    write(new File(vendor, "Q8.bin"), q7); // the same content
    write(new File(vendor, "carInfo.xml"), "<car/>".getBytes("UTF-8"));
    write(new File(wp, "backup/CarSetting.stock.apk"), csetStock);
    CarFiles.launcher = new String[] {OnlineDevice.launcherApk, CarFiles.KEPT + "Launcher.stock.apk"};
    CarFiles.known = new HashSet<>(Arrays.asList(md5(so)));
    CarFiles.room = 1;

    // the system stops the job in the middle of sending; the next round goes on with what is missing
    act(id, "approve");
    onUpload = () -> OnlineJob.stop = true;
    long cut = OnlineSync.run(ctx);
    ck(cut == OnlineSync.GO_ON && ctx.prefs.getString("error", "").isEmpty() && "0".equals(ctx.prefs.getString("send_fails", "0")), "sending cut by the system: goes on in a few seconds, no error on the screen");
    ck(steps(ctx).startsWith("+Заявка отправлена|+Установка разрешена|>Отправляем файлы магнитолы|-"), "steps: " + steps(ctx));
    OnlineJob.stop = false;
    int[] seen = {0};
    onUpload = new Runnable() { public void run() { if (++seen[0] < 200) onUpload = this; else OnlineJob.stop = true; } };
    OnlineSync.run(ctx);
    onUpload = null; OnlineJob.stop = false;
    String sentSoFar = ctx.prefs.getString("fw_sent", "");
    ck(sentSoFar.contains("launcher__Launcher.apk.c00:"), "pieces the server has are remembered: " + sentSoFar.trim().split("\n").length);
    OnlineSync.run(ctx);
    ck("building".equals(ctx.prefs.getString("state", "")), "files sent: " + ctx.prefs.getString("error", ""));
    ck(steps(ctx).equals("+Заявка отправлена|+Установка разрешена|+Файлы магнитолы отправлены|>Готовится сборка под вашу прошивку|-Установка и перезагрузка"), "steps: " + steps(ctx));
    Map<String, byte[]> got = files("/admin/device/" + id + "/zip/fw");
    ck(got.containsKey("launcher-backup") && got.containsKey("launcher") && got.containsKey("systemui"), "system files as they are and the kept stock copy: " + got.keySet());
    // every file glued back from its pieces is the file on the head unit
    Map<String, byte[]> want = new LinkedHashMap<>();
    want.put("launcher", launcher); want.put("systemui", systemui); want.put("settings", settings); want.put("launcher-backup", lbak);
    want.put("carplay", cp); want.put("carplayview", cpv); want.put("androidauto", aa); want.put("androidauto-orig", aaOrig); want.put("carplay-config", cfg);
    Map<String, String> glued = new TreeMap<>();
    for (Map.Entry<String, byte[]> g : got.entrySet()) glued.put(g.getKey(), md5(g.getValue()));
    String index = new String(got.getOrDefault("index.txt", new byte[0]), "UTF-8");
    for (String line : index.split("\n")) {
        if (line.startsWith("#") || line.trim().isEmpty()) continue;
        String[] f = line.split("\t");
        if (!got.containsKey(f[0]) || got.get(f[0]).length != Long.parseLong(f[2]) || !f[3].equals(glued.get(f[0]))) glued.put(f[0], "BAD");
    }
    ck(index.contains("\nlauncher\t") && !glued.containsValue("BAD"), "index.txt names every file with its size and md5");
    boolean same = true;
    for (Map.Entry<String, byte[]> w : want.entrySet()) same &= md5(w.getValue()).equals(glued.get(w.getKey()));
    ck(same, "glued back byte for byte: launcher, SystemUI, settings, kept copies, CarPlay, its window, Android Auto, its original, CarPlay settings: " + glued.keySet());
    ck(!glued.containsKey("systemui-backup") && !glued.containsKey("carplay-orig"), "copies the head unit does not have are skipped");
    String info = new String(got.getOrDefault("info", new byte[0]), "UTF-8");
    ck(info.contains("*************7777") && !info.contains("LVVDB21B0RD077777"), "VIN hidden in the description of the head unit");
    ck(info.contains(md5(aa)) && info.contains(md5(aaOrig)) && info.contains(md5(cp)) && info.contains(md5(lbak)),
        "description of the head unit: properties and md5 of every file the build depends on");
    // the car files came along (server up to 1.0.2) or as a set of their own
    if (newServer()) ck(!got.containsKey("car") && get("/admin/device/" + id).contains("Получены файлы для цвета авто"), "a server that asks for them gets the car files separately");
    checkCar(newServer() ? files("/admin/device/" + id + "/zip/car").get("car") : got.get("car"), false, csetStock, theme, avm, q7, so, cset, lbak);
    ck(leftovers(ctx) == 0, "copies removed after sending");
    // half a copy (no space left) never passes for the file: the content of this one changes with every look
    OnlineFiles.skipped.clear();
    RootShell rs = OnlineSync.shell(ctx);
    ck(OnlineFw.rootCopy(rs, new File(ctx.getExternalFilesDir(null), "online"), "x", "/proc/sys/kernel/random/uuid", "uuid") == null && OnlineFiles.skipped.size() == 1,
        "a copy that differs from the file is not sent, index.txt says so: " + OnlineFiles.skipped);
    ck(OnlineFw.rootCopy(rs, new File(ctx.getExternalFilesDir(null), "online"), "x", "/data/local/tmp/winpatch/none", "none") == null && OnlineFiles.skipped.size() == 1, "a file that is not there is no problem");
    rs.close();
    // pieces: small ones while the server allows many files, larger ones for a server that takes 20
    List<OnlineFiles.Source> big = new ArrayList<>();
    for (int i = 0; i < 12; i++) big.add(new OnlineFiles.Source("s" + i, new File("s" + i) { public long length() { return 23L << 20; } }, ""));
    ck(OnlineFiles.pieceSize(big, 200) == 4L << 20 && OnlineFiles.cut(big, 200).size() == 72, "4 MB pieces for a server that takes 200 files");
    ck(OnlineFiles.cut(big, 20).size() <= 19 && OnlineFiles.pieceSize(big, 20) == 24L << 20, "276 MB in 12 files fit into 20 files with index.txt: pieces of " + (OnlineFiles.pieceSize(big, 20) >> 20) + " MB");
    ck(Online.left(1 << 19, 60000, 1 << 30).isEmpty() && Online.left(10 << 20, 10000, 5 << 20).endsWith("меньше минуты") && Online.left(10 << 20, 10000, 240L << 20).endsWith("около 4 мин"), "time left: " + Online.left(10 << 20, 10000, 240L << 20));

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
    ck(Online.loading(ctx) && !Online.cancelled(ctx) && screen(false).contains("[Отменить загрузку]") && screen(false).contains("●  Скачиваем и ставим JetPatch"), "it can be cancelled in the pause, too");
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
    ck(screen(false).contains("●  Загрузка отменена") && screen(false).contains("[Продолжить загрузку]") && !screen(false).contains("[Отменить загрузку]"), "and what to press to go on");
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

    // a head unit that has its build is asked for the car files from the admin panel: now with the launcher
    if (newServer()) {
        ctx.prefs.edit().putString("car_done", "").apply();
        act(id, "car");
        long wait = OnlineSync.run(ctx);
        ck("1".equals(ctx.prefs.getString("car_done", "")) && wait == 30 && "installed".equals(ctx.prefs.getString("state", "")), "car files sent by a head unit with a build: " + ctx.prefs.getString("error", ""));
        checkCar(files("/admin/device/" + id + "/zip/car").get("car"), true, csetStock, theme, avm, q7, so, cset, lbak);
        ck(leftovers(ctx) == 0, "copies removed after sending");
        // it cannot be read: said on the screen, tried again later
        String[][] all = CarFiles.files; CarFiles.files = new String[][] {{"/none", ""}}; CarFiles.launcher = new String[] {"/none", "/none"};
        act(id, "car");
        ck(OnlineSync.run(ctx) == 60 && ctx.prefs.getString("error", "").contains("не отправлены") && "1".equals(ctx.prefs.getString("send_fails", "")), "a failure is on the screen: " + ctx.prefs.getString("error", ""));
        act(id, "nocar"); CarFiles.files = all;
        OnlineSync.run(ctx);
        ck(ctx.prefs.getString("error", "").isEmpty(), "and gone after the next round");
    }

    act(id, "logs");
    OnlineJob.stop = false;
    onUpload = () -> OnlineJob.stop = true;
    OnlineSync.run(ctx);
    ck(ctx.prefs.getString("error", "").isEmpty(), "logs cut by the system: no error on the screen " + ctx.prefs.getString("error", ""));
    onUpload = null; OnlineJob.stop = false;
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

  static boolean newServer() { return !"1.0.2".equals(System.getProperty("jps.version")); }

  /** What the installer's screen shows, buttons in brackets; {@code ask}: also the question to the server the open screen puts. */
  static String screen(boolean ask) throws Exception {
    MainActivity m = new MainActivity();
    java.lang.reflect.Method create = MainActivity.class.getDeclaredMethod("onCreate", android.os.Bundle.class); create.setAccessible(true);
    JS js = ((Ctx) android.app.Service.app).js; List<JobInfo> jobs = new ArrayList<>(js.jobs); String error = ((Ctx) android.app.Service.app).prefs.getString("error", "");
    create.invoke(m, (Object) null);
    js.jobs.clear(); js.jobs.addAll(jobs); ((Ctx) android.app.Service.app).prefs.edit().putString("error", error).apply(); // opening the screen asks, too: not counted here
    if (ask) { java.lang.reflect.Field f = MainActivity.class.getDeclaredField("asked"); f.setAccessible(true); f.setLong(m, -MainActivity_ASK); java.lang.reflect.Method q = MainActivity.class.getDeclaredMethod("ask"); q.setAccessible(true); q.invoke(m); }
    StringBuilder b = new StringBuilder(); show(m.content, b); return b.toString();
  }
  static final long MainActivity_ASK = 20000;
  static void show(android.view.View v, StringBuilder b) {
    if (v.visibility != android.view.View.VISIBLE) return;
    if (v instanceof android.widget.Button) b.append('[').append(((android.widget.TextView) v).getText()).append("]\n");
    else if (v instanceof android.widget.TextView) b.append(((android.widget.TextView) v).getText()).append('\n');
    if (v instanceof android.view.ViewGroup) for (android.view.View c : ((android.view.ViewGroup) v).children) show(c, b);
  }

  static int leftovers(Ctx ctx) { File[] l = new File(ctx.getExternalFilesDir(null), "online").listFiles(); int k = 0; for (File x : l == null ? new File[0] : l) k += x.isDirectory() ? x.list().length : 1; return k; }

  /** The steps on the screen: + done, > now, - later, x stopped. */
  static String steps(Ctx ctx) { StringBuilder b = new StringBuilder(); for (Steps s : Steps.of(ctx.prefs)) b.append(b.length() > 0 ? "|" : "").append("+>-x".charAt(s.state)).append(s.text); return b.toString(); }

  static Map<String, byte[]> unzip(byte[] zip) throws Exception {
    Map<String, byte[]> m = new TreeMap<>();
    try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(zip))) { ZipEntry e;
      while ((e = z.getNextEntry()) != null) { ByteArrayOutputStream b = new ByteArrayOutputStream(); byte[] buf = new byte[65536]; int k; while ((k = z.read(buf)) > 0) b.write(buf, 0, k); m.put(e.getName(), b.toByteArray()); } }
    return m;
  }

  /** The archive of the admin panel, label -> file: a server since 1.0.3 glues the pieces itself. */
  static Map<String, byte[]> files(String path) throws Exception {
    Map<String, ByteArrayOutputStream> m = new TreeMap<>();
    for (Map.Entry<String, byte[]> e : unzip(body(conn(path, "GET"))).entrySet()) {
        String name = e.getKey().replaceFirst("(__|/).*", "");
        if (!m.containsKey(name)) m.put(name, new ByteArrayOutputStream());
        m.get(name).write(e.getValue());
    }
    Map<String, byte[]> out = new TreeMap<>();
    for (Map.Entry<String, ByteArrayOutputStream> e : m.entrySet()) out.put(e.getKey(), e.getValue().toByteArray());
    return out;
  }

  static void checkCar(byte[] zip, boolean withLauncher, byte[] csetStock, byte[] theme, byte[] avm, byte[] q7, byte[] so, byte[] cset, byte[] lbak) throws Exception {
    Map<String, byte[]> m = zip == null ? new TreeMap<String, byte[]>() : unzip(zip);
    Map<String, String> sums = new TreeMap<>(); for (Map.Entry<String, byte[]> e : m.entrySet()) sums.put(md5(e.getValue()), e.getKey());
    String list = new String(m.getOrDefault("files.txt", new byte[0]), "UTF-8"), state = new String(m.getOrDefault("state.txt", new byte[0]), "UTF-8");
    ck("stock/CarSetting.stock.apk".equals(sums.get(md5(csetStock))) && !sums.containsKey(md5(cset)) && list.contains("изменён, вместо него штатная копия"), "car files: the stock copy (read as root) instead of the patched car settings");
    ck(sums.getOrDefault(md5(theme), "").endsWith("theme0201/theme0201.apk") && sums.getOrDefault(md5(avm), "").endsWith("AdayoAVM.apk") && sums.getOrDefault(md5(q7), "").endsWith("Q7.bin") && sums.containsValue(name(m, "carInfo.xml")), "theme, 360 cameras and their model: " + m.keySet());
    ck(!sums.containsKey(md5(so)) && list.contains(md5(so)) && list.contains("уже известен"), "a file we have is only listed");
    ck(list.contains("то же, что") && name(m, "Q8.bin").isEmpty(), "the same content is sent once");
    ck(sums.containsKey(md5(lbak)) == withLauncher, withLauncher ? "with the stock launcher" : "the launcher is among the firmware files, not here");
    ck(state.contains("incremental") && !state.contains("LVVDB21B0RD077777") && !list.contains("libmissing"), "state of the camera services, VIN hidden, nothing about files that are not there");
  }
  static String name(Map<String, byte[]> m, String end) { for (String k : m.keySet()) if (k.endsWith(end)) return k; return ""; }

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

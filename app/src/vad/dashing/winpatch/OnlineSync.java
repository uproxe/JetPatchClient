package vad.dashing.winpatch;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;
import vad.dashing.winpatch.device.RootShell;

/**
 * One round with the update server: request or state check, then what the server asks for — firmware files, logs,
 * a new build — and after an update the patches of that build. Returns seconds until the next round, 0 for none.
 */
final class OnlineSync {
    static final String W = "/data/local/tmp/winpatch";

    /** Seconds until a round stopped by the system (its time limit, a lost network) goes on from the same place. */
    static final long GO_ON = 3;

    private OnlineSync() {
    }

    static RootShell shell(Context ctx) throws Exception {
        return RootShell.Companion.open(new File(ctx.getFilesDir(), "adb"), "jetpatch-online@" + Build.MODEL);
    }

    static void close(RootShell shell) {
        if (shell != null) {
            try {
                shell.close();
            } catch (Throwable ignored) {
                // closed
            }
        }
    }

    static Net net(SharedPreferences p) throws Exception {
        Net n = new Net(OnlineConfig.server(), OnlineConfig.pin());
        n.token = p.getString("token","");
        String id = p.getString("id", "");
        n.id = id.isEmpty() ? null : id;
        n.unsent = p;
        return n;
    }

    /** Reports that did not reach the server earlier. */
    private static void sendUnsent(Net net, SharedPreferences p) {
        String all = p.getString("unsent", "");
        if (all.isEmpty()) {
            return;
        }
        p.edit().putString("unsent", "").apply();
        for (String line : all.split("\n")) {
            int i = line.indexOf('|');
            if (i > 0) {
                report(net, line.substring(0, i), line.substring(i + 1));
            }
        }
    }

    static void report(Net net, String kind, String text) {
        try {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("kind", kind);
            m.put("text", text);
            net.call("POST", "/api/v1/report", m);
        } catch (Throwable t) {
            // kept for the next round, the newest 6000 characters
            if (net.unsent != null) {
                String all = net.unsent.getString("unsent", "") + kind + "|" + text.replace('\n', ' ') + "\n";
                while (all.length() > 6000 && all.indexOf('\n') < all.length() - 1) {
                    all = all.substring(all.indexOf('\n') + 1);
                }
                net.unsent.edit().putString("unsent", all).apply();
            }
        }
    }

    static Map<String, Object> hello(Context ctx, SharedPreferences p, Net net, String appSha, boolean register) throws Exception {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        if (register) {
            m.put("token", net.token);
            String previous = p.getString("previous_token","");
            if (!previous.isEmpty()) m.put("previous_token",previous);
            m.put("vin", p.getString("vin4",""));
            m.put("model", "Jetour Dashing");
        }
        m.put("format",DataPacket.FORMAT);
        m.put("fw", OnlineDevice.firmware(p));
        m.put("app", OnlineFw.NAME);
        m.put("app_code", OnlineFw.CODE);
        m.put("app_sha256", appSha);
        m.put("can", java.util.Collections.singletonList("car")); // what the server may ask for, see CarFiles
        return net.call("POST", register ? "/api/v1/register" : "/api/v1/poll", m);
    }

    static long run(Context ctx) throws Exception {
        if (!Online.enabled() || !Online.requested(ctx)) {
            return 0;
        }
        SharedPreferences p = Online.prefs(ctx);
        try {
            Vehicle.bind(ctx,p);
        } catch (Exception ex) {
            return failed(p,ex instanceof IllegalArgumentException ? ex.getMessage() : "Проверка автомобиля недоступна");
        }
        Net net = net(p);
        String appSha = OnlineDevice.appSha(ctx, p);
        if (!appSha.isEmpty() && appSha.equals(p.getString("inst_sha", ""))) {
            // first round of a version the server has just installed: its patches first, the server is told after that
            p.edit().putString("inst_sha", "").apply();
            OnlineUpdate.cleanup(ctx);
            OnlineFw.afterUpdate(ctx, p, net, appSha);
        }
        OnlineFw.settled();
        Map<String, Object> st;
        try {
            if (net.id == null) {
                st = hello(ctx, p, net, appSha, true);
                net.id = Json.str(st, "id");
                if (!net.id.matches("[0-9a-f]{16}")) return failed(p,"Неверный номер заявки");
                p.edit().putString("id", net.id).putString("previous_token","").apply();
            } else {
                st = hello(ctx, p, net, appSha, false);
            }
        } catch (Net.HttpError e) {
            if (e.code == 401) {
                // the server no longer knows this head unit (deleted in the admin panel): next round asks again
                p.edit().putString("id", "").putString("state", "").putString("text", "Отправляю заявку заново…").apply();
                return 60;
            }
            Online.note(p, "Сервер ответил: " + e.getMessage());
            return failed(p, "Сервер ответил ошибкой " + e.code);
        } catch (Throwable e) {
            Online.note(p, "Нет связи с сервером: " + e);
            return failed(p, "Нет связи с сервером, повторю позже");
        }
        String state = Json.str(st, "state");
        String was = p.getString("state", "") + p.getString("text", "") + p.getString("error", "");
        if (!was.equals(state + Json.str(st, "text"))) {
            Online.note(p, "Сервер: " + state + ", " + Json.str(st, "text"));
        }
        p.edit().putString("state", state).putString("text", Json.str(st, "text")).putString("error", "")
                .putString("fails", "0").putString("last_ok", String.valueOf(System.currentTimeMillis())).apply();
        if (!"update".equals(state)) {
            p.edit().putString("loading", "").apply();
        }
        long poll = Math.max(30, Math.min(6 * 3600, Json.num(st, "poll")));
        sendUnsent(net, p);

        if (Json.bool(st, "upload_logs") && !OnlineJob.stop) {
            OnlineFw.sendLogs(ctx, p, net);
        }
        boolean build = "update".equals(state);
        if (!build && !Json.bool(st, "upload_fw") && !Json.bool(st, "upload_car") && !OnlineJob.stop) {
            p.edit().putString("progress", "").apply(); // left over when the app was ended while it sent something
        }
        if (Json.bool(st, "upload_fw") && !OnlineJob.stop) {
            boolean sent = OnlineFiles.send(ctx, p, net, st);
            if (OnlineJob.stop) {
                return GO_ON;
            }
            if (!sent && (!build || OnlineFiles.failed(p) < 3)) {
                return sendAgain(p);
            }
        }
        if (Json.bool(st, "upload_car") && !OnlineJob.stop) {
            // before a build goes in: the app it brings may not know how to send them; three failures do not hold it up
            boolean sent = OnlineFiles.sendCar(ctx, p, net, st);
            if (OnlineJob.stop) {
                return GO_ON;
            }
            if (!sent && (!build || OnlineFiles.failed(p) < 3)) {
                return sendAgain(p);
            }
        }
        if (!build && (Json.bool(st, "upload_fw") || Json.bool(st, "upload_car")) && !OnlineJob.stop) {
            return 30;
        }
        if (build && !OnlineJob.stop) {
            Map<String, Object> b = Json.obj(st, "build");
            if (b != null) {
                long next = OnlineUpdate.install(ctx, p, net, b, appSha);
                return next > 0 ? next : poll;
            }
        }
        if ("installed".equals(state) && !OnlineJob.stop) {
            OnlineUpdate.cleanup(ctx);
            OnlineFw.afterUpdate(ctx, p, net, appSha);
        }
        return OnlineJob.stop ? GO_ON : poll;
    }

    /** Sends a zip of logs asked for in the admin panel. */
    static void sendLogZip(Net net, File zipFile) throws Exception {
        long size = zipFile.length();
        Map<String, Object> r = net.put("/api/v1/upload/logs/" + zipFile.getName(), zipFile, 0, size, null);
        String md5 = OnlineDevice.digest("MD5", zipFile);
        if (!md5.equals(Json.str(r, "md5"))) {
            throw new IllegalStateException("логи повреждены при отправке");
        }
        Map<String, Object> f = new LinkedHashMap<String, Object>();
        f.put("name", zipFile.getName());
        f.put("size", size);
        f.put("md5", md5);
        java.util.List<Object> files = new java.util.ArrayList<Object>();
        files.add(f);
        Map<String, Object> body = new LinkedHashMap<String, Object>();
        body.put("files", files);
        net.call("POST", "/api/v1/upload/logs/done", body);
    }

    /** «Перезагрузить ГУ» of the installer: root through the head unit's own ADB, like the app's own reboot. */
    static void rebootHeadUnit(Context ctx) {
        RootShell shell = null;
        try {
            shell = shell(ctx);
            shell.rootText("sync; reboot");
        } catch (Throwable ignored) {
            // the connection drops while the head unit goes down
        } finally {
            close(shell);
        }
    }

    /** Files that did not go out: tried again after a growing pause, because collecting them is work for the head unit. */
    static long sendAgain(SharedPreferences p) {
        long[] steps = {60, 120, 300, 900, 1800};
        return steps[Math.max(0, Math.min(OnlineFiles.failed(p), steps.length) - 1)];
    }

    /** Network or server trouble: a quiet retry with a growing pause (2, 5, 15, 30, 60 min). */
    static long failed(SharedPreferences p, String text) {
        int fails = 0;
        try {
            fails = Integer.parseInt(p.getString("fails", "0"));
        } catch (NumberFormatException ignored) {
            // 0
        }
        fails++;
        p.edit().putString("fails", String.valueOf(fails)).putString("error", text).putString("progress", "").apply();
        long[] steps = {120, 300, 900, 1800, 3600};
        return steps[Math.min(fails, steps.length) - 1];
    }
}

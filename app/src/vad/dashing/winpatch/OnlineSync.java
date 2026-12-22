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
        return RootShell.Companion.open(new File(ctx.getFilesDir(), "adb"), "winpatch-online@" + Build.MODEL);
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
        n.token = Online.token(p);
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
            RootShell shell = null;
            String vin;
            try {
                try {
                    shell = shell(ctx);
                } catch (Throwable ignored) {
                    // VIN from the property only
                }
                vin = OnlineDevice.vin(shell);
            } finally {
                close(shell);
            }
            m.put("token", net.token);
            m.put("vin", OnlineDevice.vinTail(vin));
            m.put("model", "Jetour Dashing");
        }
        m.put("fw", OnlineDevice.firmware(p));
        m.put("app", OnlineFw.NAME);
        m.put("app_code", OnlineFw.CODE);
        m.put("app_sha256", appSha);
        return net.call("POST", register ? "/api/v1/register" : "/api/v1/poll", m);
    }

    static long run(Context ctx) throws Exception {
        if (!Online.enabled() || !Online.requested(ctx)) {
            return 0;
        }
        SharedPreferences p = Online.prefs(ctx);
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
                p.edit().putString("id", net.id).apply();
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
        if ("need_files".equals(state) && Json.bool(st, "upload_fw") && !OnlineJob.stop) {
            if (OnlineFiles.send(ctx, p, net)) {
                return 30;
            }
            return OnlineJob.stop ? GO_ON : Math.min(poll, 300);
        }
        if ("update".equals(state) && !OnlineJob.stop) {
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

package vad.dashing.winpatch;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.provider.Settings;
import java.nio.charset.StandardCharsets;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import vad.dashing.winpatch.device.RootShell;

/** Reproducible only on the same head unit, Android user and signing identity. */
final class Vehicle {
    static final String FW = "1742980640";
    private Vehicle() {}

    static boolean supported(String build) { return FW.equals(build); }

    static String credential(String vin, String androidId) throws Exception {
        if (vin == null || !vin.matches("[A-HJ-NPR-Z0-9]{13}[0-9]{4}") || vin.matches("(.)\\1{16}"))
            throw new IllegalArgumentException("Не удалось прочитать VIN. Дождитесь запуска ГУ и повторите.");
        if (androidId == null || !androidId.matches("[0-9A-Fa-f]{1,16}") || androidId.matches("0+") ||
                "9774d56d682e549c".equalsIgnoreCase(androidId))
            throw new IllegalArgumentException("Нет идентификатора ГУ. Повторите после запуска Android.");
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(androidId.toLowerCase(java.util.Locale.ROOT).getBytes(StandardCharsets.US_ASCII),
                "HmacSHA256"));
        return OnlineDevice.hex(mac.doFinal(("JetPatch/vehicle/v1/" + vin).getBytes(StandardCharsets.US_ASCII)));
    }

    static void bind(Context ctx, SharedPreferences p) throws Exception {
        if (!supported(Build.VERSION.INCREMENTAL))
            throw new IllegalArgumentException("Нужна прошивка V00.05.09. Заявка не отправлена.");
        String vin = OnlineDevice.normalizeVin(OnlineDevice.sysprop(OnlineDevice.VIN_PROP));
        if (vin.length()!=17) {
            RootShell sh = null;
            try {
                try { sh = OnlineSync.shell(ctx); } catch (Exception ignored) {}
                vin = OnlineDevice.vin(sh);
            } finally { OnlineSync.close(sh); }
        }
        String token = credential(vin, Settings.Secure.getString(ctx.getContentResolver(), "android_id"));
        String before = p.getString("token", "");
        if (!token.equals(before) || !"1".equals(p.getString("bound", ""))) {
            // Only a valid credential from an in-place installation can migrate its approval.
            boolean migrate = p.getString("bound","").isEmpty() && before.matches("[0-9a-f]{64}");
            p.edit().putString("previous_token",migrate ? before : "").putString("token",token)
                .putString("vin4",OnlineDevice.vinTail(vin)).putString("bound","1")
                .putString("state","").putString("id","").putString("hand","").putString("inst_sha","")
                .putString("inst_build","").putString("client_block","").apply();
        }
    }
}

package vad.dashing.winpatch;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import java.io.File;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Only full releases that can replace the installed client via Android Package Manager. */
final class ReleaseCheck {
    private static final Pattern VERSION=Pattern.compile("([0-9]+)\\.([0-9]+)\\.([0-9]+)(?:[-+][A-Za-z0-9._-]+)?");
    private static final String PKG="vad.dashing.winpatch";
    private ReleaseCheck() {}

    static boolean supported(String name) {
        if (name==null || name.length()>96) return false;
        Matcher m=VERSION.matcher(name.trim());
        if (!m.matches()) return false;
        try {
            int major=Integer.parseInt(m.group(1)), minor=Integer.parseInt(m.group(2));
            int patch=Integer.parseInt(m.group(3));
            return major>2 || (major==2 && (minor>4 || (minor==4 && patch>=3)));
        } catch (NumberFormatException ex) { return false; }
    }

    private static Signature currentSigner(PackageInfo p) {
        if(p==null || p.signingInfo==null) return null;
        Signature[] sig=p.signingInfo.getApkContentsSigners();
        return sig!=null && sig.length==1?sig[0]:null;
    }

    static String inspect(Context context,File file,String name,long code) throws Exception {
        PackageManager pm=context.getPackageManager();
        PackageInfo apk=pm.getPackageArchiveInfo(file.getAbsolutePath(),PackageManager.GET_SIGNING_CERTIFICATES);
        if(apk==null)return "Не удалось прочитать APK или проверить его подпись.";
        if(!PKG.equals(apk.packageName))return "На сервере выбран другой пакет.";
        if(!supported(apk.versionName) || apk.versionCode<=OnlineFw.CODE)return "Нужна полная сборка JetPatch 2.4.3 или новее.";
        if(name!=null && (!name.equals(apk.versionName) || code!=apk.versionCode))return "Версия APK не совпадает с данными сервера.";
        PackageInfo self=pm.getPackageInfo(context.getPackageName(),PackageManager.GET_SIGNING_CERTIFICATES);
        Signature ours=currentSigner(self), theirs=currentSigner(apk);
        if(ours==null || theirs==null || !ours.equals(theirs))
            return "Подпись сборки отличается от подписи клиента. Назначьте на сервере APK из того же комплекта.";
        return null;
    }
}

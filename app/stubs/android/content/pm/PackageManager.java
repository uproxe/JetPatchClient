package android.content.pm;
public abstract class PackageManager {
 public static final int GET_SIGNING_CERTIFICATES=0x08000000;
 public abstract android.content.Intent getLaunchIntentForPackage(String p);
 public abstract PackageInstaller getPackageInstaller();
 public PackageInfo getPackageArchiveInfo(String path,int flags){return null;}
 public PackageInfo getPackageInfo(String packageName,int flags)throws Exception{return null;}
}

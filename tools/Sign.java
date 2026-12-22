import com.android.apksig.ApkSigner;
import java.io.File;
import java.io.FileInputStream;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.Collections;
import java.util.List;

public class Sign {
  // args: in out keystore.p12 alias password minSdk
  public static void main(String[] a) throws Exception {
    KeyStore ks = KeyStore.getInstance("PKCS12");
    try (FileInputStream in = new FileInputStream(a[2])) { ks.load(in, a[4].toCharArray()); }
    PrivateKey key = (PrivateKey) ks.getKey(a[3], a[4].toCharArray());
    X509Certificate cert = (X509Certificate) ks.getCertificate(a[3]);
    List<X509Certificate> chain = Collections.singletonList(cert);
    ApkSigner.SignerConfig sc = new ApkSigner.SignerConfig.Builder("CERT", key, chain).build();
    ApkSigner signer = new ApkSigner.Builder(Collections.singletonList(sc))
        .setInputApk(new File(a[0]))
        .setOutputApk(new File(a[1]))
        .setMinSdkVersion(Integer.parseInt(a[5]))
        .setV1SigningEnabled(true)
        .setV2SigningEnabled(true)
        .setV3SigningEnabled(true)
        .setAlignmentPreserved(false)
        .setLibraryPageAlignmentBytes(4096)
        .setCreatedBy("winpatch-cpfix")
        .build();
    signer.sign();
    System.out.println("signed " + a[1]);
  }
}

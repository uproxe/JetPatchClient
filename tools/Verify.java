import com.android.apksig.ApkVerifier;
import java.io.File;
import java.security.MessageDigest;
public class Verify {
  public static void main(String[] a) throws Exception {
    ApkVerifier.Result r = new ApkVerifier.Builder(new File(a[0])).setMinCheckedPlatformVersion(Integer.parseInt(a[1])).build().verify();
    System.out.println("verified=" + r.isVerified() + " v1=" + r.isVerifiedUsingV1Scheme() + " v2=" + r.isVerifiedUsingV2Scheme() + " v3=" + r.isVerifiedUsingV3Scheme());
    for (ApkVerifier.IssueWithParams e : r.getErrors()) System.out.println("ERROR " + e);
    for (ApkVerifier.IssueWithParams w : r.getWarnings()) System.out.println("WARN " + w);
    MessageDigest md = MessageDigest.getInstance("SHA-256");
    byte[] d = md.digest(r.getSignerCertificates().get(0).getEncoded());
    StringBuilder sb = new StringBuilder();
    for (byte b : d) sb.append(String.format("%02X:", b));
    System.out.println("cert sha256=" + sb.substring(0, sb.length() - 1));
  }
}

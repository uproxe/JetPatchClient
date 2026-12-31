package android.content.pm;
public class Signature {
  private final byte[] bytes;
  public Signature(byte[] b){bytes=b;}
  public boolean equals(Object o){return o instanceof Signature && java.util.Arrays.equals(bytes,((Signature)o).bytes);}
  public int hashCode(){return java.util.Arrays.hashCode(bytes);}
}

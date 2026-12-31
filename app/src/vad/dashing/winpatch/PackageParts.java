package vad.dashing.winpatch;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Vehicle-specific data files. The cache contains only sealed records. */
final class PackageParts extends InputStream {
    static final int PART = 1 << 20;
    static final int EXTRA = 12 + 16;
    static final int RECORD = PART + EXTRA;

    private final DataInputStream input;
    private final SecretKeySpec key;
    private long remaining;
    private int index;
    private ByteArrayInputStream current;

    static SecretKeySpec key(String token, String hash) throws GeneralSecurityException {
        Mac mac=Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(token.getBytes(StandardCharsets.US_ASCII),"HmacSHA256"));
        String label="JetPatch/JPD1/"+Vehicle.FW+"/"+hash;
        return new SecretKeySpec(mac.doFinal(label.getBytes(StandardCharsets.US_ASCII)),"AES");
    }

    static byte[] open(SecretKeySpec key, int index, byte[] raw) throws IOException {
        try {
            Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,raw,0,12));
            c.updateAAD(Integer.toString(index).getBytes(StandardCharsets.US_ASCII));
            return c.doFinal(raw,12,raw.length-12);
        } catch (GeneralSecurityException ex) {
            throw new IOException("Не удалось проверить часть пакета",ex);
        }
    }

    static long received(File file, long size) {
        long sealed=size+((size+PART-1)/PART)*EXTRA;
        if(file.length()==sealed) return size;
        return file.length()>sealed?0:(file.length()/RECORD)*PART;
    }

    PackageParts(File file, long size, String token, String hash) throws Exception {
        key=key(token,hash);
        remaining=size;
        input=new DataInputStream(new FileInputStream(file));
    }

    private boolean availableRecord() throws IOException {
        if(current!=null && current.available()>0) return true;
        if(remaining==0) return false;
        int n=(int)Math.min(PART,remaining);
        byte[] raw=new byte[n+EXTRA];
        input.readFully(raw);
        current=new ByteArrayInputStream(open(key,index++,raw));
        remaining-=n;
        return true;
    }

    @Override public int read() throws IOException {return availableRecord()?current.read():-1;}
    @Override public int read(byte[] b,int off,int len) throws IOException {
        if(len==0)return 0;
        return availableRecord()?current.read(b,off,len):-1;
    }
    @Override public void close() throws IOException {input.close();}
}

package vad.dashing.winpatch;

import java.io.*;
import java.util.zip.GZIPInputStream;
import java.security.*;

/** Reconstruct the original, signed Android package without unpacking any archive paths. */
final class DataPacket {
    static final long BASE = 21079995L;
    static final long LIMIT = 512L << 20;
    static final String FORMAT = "JPD1";
    static final String RELEASE = "31c1ebbee3907a88ba43e06f2ac28bfe6fc173866efbef22b05a684eab438d1a";
    private DataPacket() {}

    private static void copy(InputStream src, OutputStream dst, long count) throws IOException {
        byte[] buf = new byte[131072];
        while(count > 0) {
            if (OnlineJob.stop) throw new InterruptedIOException("Операция прервана");
            int n=src.read(buf,0,(int)Math.min(count,buf.length));
            if(n<=0) throw new EOFException("Пакет неполный");
            dst.write(buf,0,n);
            count-=n;
        }
    }

    static void restore(InputStream data, InputStream resource, File apk, long size, String expected, String packetSha) throws Exception {
        File tmp = new File(apk.getPath()+".tmp");
        MessageDigest packet=MessageDigest.getInstance("SHA-256");
        try (InputStream seed=resource;
             DataInputStream in=new DataInputStream(new BufferedInputStream(new DigestInputStream(data,packet)))) {
            if(in.readInt()!=0x4a504431) throw new IOException("Ожидался пакет JPD1");
            long offset=in.readLong();
            if(size<=BASE || size>LIMIT || size!=in.readLong() || offset<=0 || offset>=size-BASE)
                throw new IOException("Некорректные границы пакета");
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            try (GZIPInputStream gz=new GZIPInputStream(in,131072);
                 FileOutputStream file=new FileOutputStream(tmp);
                 DigestOutputStream out=new DigestOutputStream(file,digest)) {
                copy(gz,out,offset);
                copy(seed,out,BASE);
                copy(gz,out,size-offset-BASE);
                if(gz.read()!=-1 || seed.read()!=-1) throw new IOException("Лишние данные в пакете");
                file.getFD().sync();
            }
            if(!packetSha.equals(OnlineDevice.hex(packet.digest()))) throw new IOException("Не совпадает хеш JPD1");
            if(tmp.length()!=size || !expected.equals(OnlineDevice.hex(digest.digest())))
                throw new IOException("Контрольная сумма JetPatch не совпала");
            if(!tmp.renameTo(apk)) throw new IOException("Не удалось сохранить JetPatch");
        } finally { tmp.delete(); }
    }
}

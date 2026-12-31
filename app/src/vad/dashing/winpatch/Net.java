package vad.dashing.winpatch;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.URL;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Base64;
import java.util.Map;
import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * HTTPS to the update server. The server certificate is self-signed: instead of certificate authorities the key of
 * the server certificate is compared with the pin built into the app, so nobody else can answer for the server.
 */
final class Net {
    static final class HttpError extends IOException {
        final int code;

        HttpError(int code, String message) {
            super("HTTP " + code + (message == null || message.isEmpty() ? "" : ": " + message));
            this.code = code;
        }
    }

    interface Progress {
        /** Returns false to stop. */
        boolean at(long done, long total);
    }

    private final String base;
    private final String pin;
    private final SSLSocketFactory factory;
    String id;
    String token;
    /** Where reports that could not be sent wait (null: they are dropped). */
    android.content.SharedPreferences unsent;

    Net(String base, final String pin) throws Exception {
        this.base = base;
        this.pin = pin;
        X509TrustManager tm = new X509TrustManager() {
            @Override
            public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                throw new CertificateException("client certificates are not used");
            }

            @Override
            public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                if (chain == null || chain.length == 0 || !pin.equals(pinOf(chain[0]))) {
                    throw new CertificateException("server key does not match the pin");
                }
            }

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        };
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(null, new TrustManager[] {tm}, null);
        factory = ctx.getSocketFactory();
    }

    static String pinOf(X509Certificate cert) throws CertificateException {
        try {
            byte[] spki = cert.getPublicKey().getEncoded();
            return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(spki));
        } catch (Exception e) {
            throw new CertificateException(e);
        }
    }

    private static final HostnameVerifier ANY_NAME = new HostnameVerifier() {
        @Override
        public boolean verify(String hostname, SSLSession session) {
            return true; // the identity is the pinned key, see checkServerTrusted
        }
    };

    private HttpsURLConnection open(String method, String path, int readTimeout) throws IOException {
        HttpsURLConnection c = (HttpsURLConnection) new URL(base + path).openConnection();
        c.setSSLSocketFactory(factory);
        c.setHostnameVerifier(ANY_NAME);
        c.setConnectTimeout(20000);
        c.setReadTimeout(readTimeout);
        c.setUseCaches(false);
        c.setInstanceFollowRedirects(false);
        c.setRequestMethod(method);
        c.setRequestProperty("X-JP-Firmware",android.os.Build.VERSION.INCREMENTAL);
        c.setRequestProperty("Accept-Encoding", "identity");
        if (id != null && token != null) {
            c.setRequestProperty("X-JP-Id", id);
            c.setRequestProperty("X-JP-Token", token);
        }
        return c;
    }

    private static byte[] readAll(InputStream in, int limit) throws IOException {
        if (in == null) {
            return new byte[0];
        }
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (out.size() + n > limit) {
                    throw new IOException("answer too long");
                }
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    private static Map<String, Object> answer(HttpsURLConnection c) throws IOException {
        int code = c.getResponseCode();
        if (code / 100 != 2) {
            String msg = "";
            try {
                msg = Json.str(Json.parseObject(new String(readAll(c.getErrorStream(), 65536), "UTF-8")), "error");
            } catch (Throwable ignored) {
                // no json
            }
            throw new HttpError(code, msg);
        }
        try {
            return Json.parseObject(new String(readAll(c.getInputStream(), 1 << 20), "UTF-8"));
        } catch (IllegalArgumentException e) {
            throw new IOException("bad answer");
        }
    }

    Map<String, Object> call(String method, String path, Map<String, Object> body) throws IOException {
        HttpsURLConnection c = open(method, path, 60000);
        try {
            if (body != null) {
                byte[] data = Json.write(body).getBytes("UTF-8");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                c.setFixedLengthStreamingMode(data.length);
                OutputStream out = c.getOutputStream();
                out.write(data);
                out.close();
            }
            return answer(c);
        } finally {
            c.disconnect();
        }
    }

    /** PUT of a piece of a file (offset, length) as the request body. */
    Map<String, Object> put(String path, File file, long offset, long length, Progress progress) throws IOException {
        HttpsURLConnection c = open("PUT", path, 120000);
        RandomAccessFile in = new RandomAccessFile(file, "r");
        try {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/octet-stream");
            c.setFixedLengthStreamingMode(length);
            in.seek(offset);
            OutputStream out = c.getOutputStream();
            byte[] buf = new byte[64 * 1024];
            long done = 0;
            while (done < length) {
                int n = in.read(buf, 0, (int) Math.min(buf.length, length - done));
                if (n <= 0) {
                    throw new IOException("file changed while sending");
                }
                out.write(buf, 0, n);
                done += n;
                if (progress != null && !progress.at(done, length)) {
                    throw new IOException("stopped");
                }
            }
            out.close();
            return answer(c);
        } finally {
            in.close();
            c.disconnect();
        }
    }

    /** Resume only at a complete record. Each file is authorized separately. */
    void download(String path, File file, long total, String hash, Progress progress) throws Exception {
        long have=PackageParts.received(file,total);
        if(have==total) return;
        int index=(int)(have/PackageParts.PART);
        javax.crypto.spec.SecretKeySpec key=PackageParts.key(token,hash);
        try (RandomAccessFile out=new RandomAccessFile(file,"rw")) {
            out.setLength((long)index*PackageParts.RECORD);
            out.seek(out.length());
            while(have<total) {
                int n=(int)Math.min(total-have,PackageParts.PART);
                HttpsURLConnection c=open("GET",path+"/"+index,30000);
                try {
                    int status=c.getResponseCode();
                    if(status!=200) throw new HttpError(status,"Пакет недоступен");
                    byte[] data=new byte[n+PackageParts.EXTRA];
                    try(java.io.DataInputStream in=new java.io.DataInputStream(c.getInputStream())){
                        in.readFully(data);
                        if(in.read()!=-1) throw new IOException("Неверная длина файла");
                    }
                    PackageParts.open(key,index,data);
                    out.write(data);
                    index++;
                    have+=n;
                    if(progress!=null && !progress.at(have,total))throw new IOException("stopped");
                } finally { c.disconnect(); }
            }
        }
    }
}

package vad.dashing.winpatch.device;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.concurrent.TimeUnit;
import javax.crypto.Cipher;

/**
 * Root commands through the head unit's own adbd on 127.0.0.1:5555 (the firmware is a debug build): an ADB
 * connection, "su 0 sh -c '…'" over the shell service. Same calls and the same key files (keys/adb_key,
 * keys/adb_key.pub) as the full app, so after the full app replaces this one it uses the same, already allowed key.
 */
public final class RootShell implements AutoCloseable {
    public static final Companion Companion = new Companion();

    public static final class Companion {
        public final RootShell open(File keys, String name) throws Exception {
            if (!portOpen()) {
                enableTcpAdb();
            }
            RootShell s = new RootShell();
            try {
                s.connect(keys, name);
            } catch (Exception e) {
                s.close();
                throw e;
            }
            return s;
        }
    }

    static final int CNXN = 0x4e584e43;
    static final int AUTH = 0x48545541;
    static final int OPEN = 0x4e45504f;
    static final int OKAY = 0x59414b4f;
    static final int CLSE = 0x45534c43;
    static final int WRTE = 0x45545257;
    static final int VERSION = 0x01000001;
    static final int MAX_DATA = 256 * 1024;
    /** adbd port; a field so the desktop checks can point it at their own adbd. */
    static int port = 5555;
    /** The setprop program and how long to wait for adbd, fields for the same reason. */
    static String setprop = "setprop";
    static int waitMs = 15000;
    private static final byte[] SHA1_INFO = {0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14};

    private Socket socket;
    private InputStream in;
    private OutputStream out;
    private int nextId = 1;
    private int maxData = 4096;

    private RootShell() {
    }

    static final class Msg {
        int cmd;
        int arg0;
        int arg1;
        byte[] data;
    }

    private void send(int cmd, int arg0, int arg1, byte[] data) throws IOException {
        if (data == null) {
            data = new byte[0];
        }
        int sum = 0;
        for (byte b : data) {
            sum += b & 0xff;
        }
        ByteBuffer h = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        h.putInt(cmd).putInt(arg0).putInt(arg1).putInt(data.length).putInt(sum).putInt(~cmd);
        out.write(h.array());
        out.write(data);
        out.flush();
    }

    private void readFully(byte[] b) throws IOException {
        int off = 0;
        while (off < b.length) {
            int n = in.read(b, off, b.length - off);
            if (n < 0) {
                throw new EOFException("ADB connection closed");
            }
            off += n;
        }
    }

    private Msg read() throws IOException {
        byte[] hb = new byte[24];
        readFully(hb);
        ByteBuffer h = ByteBuffer.wrap(hb).order(ByteOrder.LITTLE_ENDIAN);
        Msg m = new Msg();
        m.cmd = h.getInt();
        m.arg0 = h.getInt();
        m.arg1 = h.getInt();
        int len = h.getInt();
        h.getInt();
        int magic = h.getInt();
        if (magic != ~m.cmd || len < 0 || len > 1024 * 1024) {
            throw new IOException("bad ADB message");
        }
        m.data = new byte[len];
        readFully(m.data);
        return m;
    }

    /** False only when nothing listens there: a slow adbd (timeouts) counts as open. */
    static boolean portOpen() {
        for (int i = 0; i < 3; i++) {
            Socket s = new Socket();
            try {
                s.connect(new InetSocketAddress("127.0.0.1", port), 3000);
                return true;
            } catch (SocketTimeoutException e) {
                // busy: once more
            } catch (IOException e) {
                return false;
            } finally {
                try {
                    s.close();
                } catch (IOException ignored) {
                    // closed
                }
            }
        }
        return true;
    }

    private static void setprop(String name, String value) {
        try {
            Process p = new ProcessBuilder(setprop, name, value).redirectErrorStream(true).start();
            p.getOutputStream().close();
            p.waitFor(5, TimeUnit.SECONDS);
        } catch (Throwable ignored) {
            // the port tells
        }
    }

    /** ADB over the network is off on this head unit: turns it on and waits for it. */
    static void enableTcpAdb() throws IOException {
        for (int i = 0; i < 2; i++) {
            setprop("persist.adb.tcp.port", "5555");
            setprop("service.adb.tcp.port", "5555");
            setprop("ctl.restart", "adbd");
            long end = System.currentTimeMillis() + waitMs;
            while (System.currentTimeMillis() < end) {
                try {
                    Thread.sleep(300);
                } catch (InterruptedException e) {
                    throw new IOException("прервано");
                }
                if (portOpen()) {
                    return;
                }
            }
        }
        throw new IOException("ADB магнитолы не включился");
    }

    private void connect(File keysDir, String name) throws Exception {
        socket = new Socket();
        socket.connect(new InetSocketAddress("127.0.0.1", port), 5000);
        socket.setSoTimeout(30000);
        in = socket.getInputStream();
        out = socket.getOutputStream();
        send(CNXN, VERSION, MAX_DATA, "host::\0".getBytes("UTF-8"));
        KeyPair keys = null;
        int tries = 0;
        while (true) {
            Msg m = read();
            if (m.cmd == CNXN) {
                maxData = Math.max(4096, Math.min(m.arg1, MAX_DATA));
                break;
            }
            if (m.cmd != AUTH || m.arg0 != 1) {
                throw new IOException("unexpected ADB answer");
            }
            if (keys == null) {
                keys = loadOrCreate(keysDir);
            }
            if (tries == 0) {
                send(AUTH, 2, 0, sign(keys.getPrivate(), m.data));
            } else if (tries == 1) {
                // key not allowed yet: the head unit asks on screen once
                send(AUTH, 3, 0, publicPayload(keys.getPublic(), name));
                socket.setSoTimeout(60000);
            } else {
                throw new IOException("ADB authentication rejected");
            }
            tries++;
        }
        socket.setSoTimeout(180000);
    }

    static KeyPair loadOrCreate(File dir) throws Exception {
        File priv = new File(dir, "adb_key");
        File pub = new File(dir, "adb_key.pub");
        KeyFactory kf = KeyFactory.getInstance("RSA");
        if (priv.isFile() && pub.isFile()) {
            try {
                PrivateKey p = kf.generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(text(priv).trim())));
                PublicKey q = kf.generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(text(pub).trim())));
                return new KeyPair(q, p);
            } catch (Exception ignored) {
                // new pair
            }
        }
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        KeyPair kp = g.generateKeyPair();
        dir.mkdirs();
        writeAtomically(priv, Base64.getEncoder().encodeToString(kp.getPrivate().getEncoded()));
        writeAtomically(pub, Base64.getEncoder().encodeToString(kp.getPublic().getEncoded()));
        return kp;
    }

    private static String text(File f) throws IOException {
        FileInputStream i = new FileInputStream(f);
        try {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = i.read(buf)) > 0) {
                b.write(buf, 0, n);
            }
            return b.toString("UTF-8");
        } finally {
            i.close();
        }
    }

    private static void writeAtomically(File f, String s) throws IOException {
        File tmp = new File(f.getPath() + ".tmp");
        FileOutputStream o = new FileOutputStream(tmp);
        try {
            o.write(s.getBytes("UTF-8"));
            o.getFD().sync();
        } finally {
            o.close();
        }
        if (!tmp.renameTo(f)) {
            throw new IOException("cannot write " + f);
        }
    }

    /** RSA PKCS#1 v1.5 over the token as a SHA-1 digest (what adbd checks). */
    static byte[] sign(PrivateKey key, byte[] token) throws Exception {
        byte[] info = new byte[SHA1_INFO.length + token.length];
        System.arraycopy(SHA1_INFO, 0, info, 0, SHA1_INFO.length);
        System.arraycopy(token, 0, info, SHA1_INFO.length, token.length);
        try {
            Signature s = Signature.getInstance("NONEwithRSA");
            s.initSign(key);
            s.update(info);
            return s.sign();
        } catch (Exception e) {
            Cipher c = Cipher.getInstance("RSA/ECB/PKCS1Padding");
            c.init(Cipher.ENCRYPT_MODE, key);
            return c.doFinal(info);
        }
    }

    /** The public key in adbd's format (2048-bit modulus, n0inv, R² mod n, little-endian), base64 and a name. */
    static byte[] publicPayload(PublicKey key, String name) throws Exception {
        RSAPublicKey rsa = (RSAPublicKey) key;
        BigInteger n = rsa.getModulus();
        BigInteger r32 = BigInteger.ONE.shiftLeft(32);
        BigInteger n0inv = n.mod(r32).modInverse(r32).negate().mod(r32);
        BigInteger rr = BigInteger.ONE.shiftLeft(4096).mod(n);
        ByteBuffer b = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(64).putInt(n0inv.intValue());
        b.put(littleEndian(n, 256)).put(littleEndian(rr, 256));
        b.putInt(rsa.getPublicExponent().intValue());
        String s = Base64.getEncoder().encodeToString(b.array()) + " " + name + "\0";
        return s.getBytes("UTF-8");
    }

    static byte[] littleEndian(BigInteger v, int len) {
        byte[] be = v.toByteArray();
        byte[] le = new byte[len];
        for (int i = 0; i < len && i < be.length; i++) {
            le[i] = be[be.length - 1 - i];
        }
        return le;
    }

    /** Runs one ADB service to its end and returns what it wrote. */
    private synchronized String service(String name) throws IOException {
        int local = nextId++;
        send(OPEN, local, 0, (name + "\0").getBytes("UTF-8"));
        ByteArrayOutputStream text = new ByteArrayOutputStream();
        int remote = 0;
        while (true) {
            Msg m = read();
            if (m.arg1 != local) {
                continue;
            }
            if (m.cmd == OKAY) {
                remote = m.arg0;
            } else if (m.cmd == WRTE) {
                remote = m.arg0;
                text.write(m.data);
                send(OKAY, local, remote, null);
            } else if (m.cmd == CLSE) {
                if (remote == 0) {
                    throw new IOException("ADB shell service rejected");
                }
                send(CLSE, local, m.arg0, null);
                return text.toString("UTF-8");
            }
        }
    }

    public final String shell(String command) throws IOException {
        return service("shell:" + command);
    }

    public final String rootText(String command) throws IOException {
        if (command.indexOf('\'') >= 0) {
            throw new IllegalArgumentException("single quote in root command");
        }
        return shell("su 0 sh -c '" + command + "'");
    }

    /** Writes a file as root, through a .part file (base64 pieces). */
    public final void writeFile(String path, byte[] data) throws IOException {
        String part = path + ".part";
        rootText(": > " + part);
        // one shell argument is at most 128 KB on Linux: 48 KB of data is 64 KB of base64
        int piece = Math.max(1024, Math.min(48 * 1024, (maxData - 512) / 4 * 3 / 1024 * 1024));
        for (int off = 0; off < data.length; off += piece) {
            byte[] chunk = new byte[Math.min(piece, data.length - off)];
            System.arraycopy(data, off, chunk, 0, chunk.length);
            rootText("echo " + Base64.getEncoder().encodeToString(chunk) + " | base64 -d >> " + part);
        }
        rootText("mv -f " + part + " " + path);
    }

    @Override
    public void close() {
        try {
            if (socket != null) {
                socket.close();
            }
        } catch (IOException ignored) {
            // closed
        }
    }
}

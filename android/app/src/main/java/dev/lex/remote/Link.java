package dev.lex.remote;

import org.json.JSONException;
import org.json.JSONObject;
import org.conscrypt.Conscrypt;

import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Base64;
import java.util.concurrent.Callable;
import javax.net.ssl.*;

/** One pinned TLS lane. A relay wraps the same stream in a second, hostname-verified TLS connection. */
public final class Link implements Closeable {
    public static final int CHUNK = 256 * 1024;
    public final String pin, nonce, pc;
    private final SSLSocket socket;
    private final Socket transport;
    private final DataInputStream in;
    private final DataOutputStream out;

    public static JSONObject msg(String op, Object... fields) throws JSONException {
        JSONObject result = new JSONObject().put("op", op);
        for (int i = 0; i < fields.length; i += 2) result.put((String) fields[i], fields[i + 1]);
        return result;
    }
    private static String hex(byte[] bytes) {
        StringBuilder s = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) { s.append(Character.forDigit((b >>> 4) & 15, 16)); s.append(Character.forDigit(b & 15, 16)); }
        return s.toString();
    }
    public static String digest(InputStream input) throws IOException, GeneralSecurityException {
        MessageDigest h = MessageDigest.getInstance("SHA-256");
        byte[] buf = new byte[CHUNK];
        for (int n; (n = input.read(buf)) != -1;) h.update(buf, 0, n);
        return hex(h.digest());
    }
    private static String fingerprint(X509Certificate cert) throws GeneralSecurityException {
        return hex(MessageDigest.getInstance("SHA-256").digest(cert.getEncoded()));
    }
    private static String line(InputStream in) throws IOException {
        StringBuilder s = new StringBuilder();
        while (s.length() < 100) {
            int b = in.read();
            if (b == -1) throw new EOFException();
            if (b == 10) return s.toString();
            s.append((char)b);
        }
        throw new IOException("Invalid relay reply");
    }

    /** A null expectedPin is permitted only while explicitly pairing locally with two-display confirmation. */
    public static Link connect(Socket connected, String host, int port, String expectedPin, String ticket, boolean pairing)
            throws Exception {
        if (expectedPin == null && (!pairing || ticket != null)) throw new CertificateException("Missing paired PC identity");
        try {
            connected.setTcpNoDelay(true);
            connected.setSoTimeout(9000);
            Socket transport = connected;
            if (ticket != null) {
                if (!ticket.matches("[0-9a-f]{64}")) throw new IOException("Invalid relay route");
                SSLSocket outer = (SSLSocket)((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(connected, host, port, true);
                SSLParameters p = outer.getSSLParameters();
                p.setEndpointIdentificationAlgorithm("HTTPS"); outer.setSSLParameters(p);
                outer.startHandshake();
                outer.getOutputStream().write(("JOIN " + ticket + "\n").getBytes(StandardCharsets.US_ASCII));
                outer.getOutputStream().flush();
                if (!line(outer.getInputStream()).equals("GO")) throw new IOException("PC unavailable at relay");
                transport = outer;
            }
            // A layered relay socket must read/write the outer TLS stream. A native
            // FD-backed inner socket could instead write directly to the underlying TCP fd.
            SSLContext ctx = ticket == null ? SSLContext.getInstance("TLS") : SSLContext.getInstance("TLS", RelayProvider.INSTANCE);
            ctx.init(null, new TrustManager[]{new X509TrustManager() {
                public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
                public void checkClientTrusted(X509Certificate[] c, String a) throws CertificateException { throw new CertificateException(); }
                public void checkServerTrusted(X509Certificate[] c, String a) throws CertificateException {
                    if (c == null || c.length == 0) throw new CertificateException("Missing PC certificate");
                    c[0].checkValidity();
                    try {
                        if (expectedPin != null && !fingerprint(c[0]).equals(expectedPin)) throw new CertificateException("Paired PC fingerprint changed");
                    } catch (GeneralSecurityException e) { throw new CertificateException(e); }
                }
            }}, null);
            SSLSocketFactory factory = ctx.getSocketFactory();
            if (ticket != null) Conscrypt.setUseEngineSocket(factory, true);
            SSLSocket tls = (SSLSocket)factory.createSocket(transport, host, port, true);
            java.util.ArrayList<String> protocols = new java.util.ArrayList<>();
            for (String protocol : tls.getSupportedProtocols()) if (protocol.equals("TLSv1.3") || protocol.equals("TLSv1.2")) protocols.add(protocol);
            tls.setEnabledProtocols(protocols.toArray(new String[0]));
            tls.setSoTimeout(9000); tls.startHandshake();
            return new Link(tls, connected);
        } catch (Exception e) { connected.close(); throw e; }
    }

    private static final class RelayProvider {
        static final Provider INSTANCE = Conscrypt.newProvider();
    }

    private Link(SSLSocket s, Socket connected) throws Exception {
        socket = s;
        transport = connected;
        in = new DataInputStream(s.getInputStream());
        out = new DataOutputStream(s.getOutputStream());
        pin = fingerprint((X509Certificate)s.getSession().getPeerCertificates()[0]);
        JSONObject hello = read();
        if (!hello.getString("op").equals("hello") || hello.getInt("v") != 1) throw new IOException("Unsupported Lex version");
        pc = hello.getString("pc"); nonce = hello.getString("nonce");
    }
    public String beginPair(KeyPair key, String name) throws Exception {
        socket.setSoTimeout(95000);
        JSONObject confirm = request(signed(key, "pair", "", "").put("name", name));
        if (!confirm.getString("op").equals("compare")) throw new IOException("Pairing unavailable");
        String material = "lex-pair-v1\n" + pin + "\n" + nonce + "\n" + publicKey(key);
        String code = hex(MessageDigest.getInstance("SHA-256").digest(material.getBytes(StandardCharsets.UTF_8))).substring(0,12).toUpperCase(java.util.Locale.ROOT);
        return code.substring(0,4) + " " + code.substring(4,8) + " " + code.substring(8);
    }
    public void finishPair(boolean allow) throws Exception {
        if (!request(msg("confirm", "allow", allow)).getString("op").equals("paired")) throw new IOException("Pairing declined");
    }
    private static String publicKey(KeyPair key) { return Base64.getEncoder().encodeToString(key.getPublic().getEncoded()); }
    private JSONObject signed(KeyPair key, String op, String lane, String session) throws Exception {
        String challenge = String.join("\n", "lex-v1", pin, nonce, op, lane, session);
        Signature sig = Signature.getInstance("SHA256withECDSA"); sig.initSign(key.getPrivate());
        sig.update(challenge.getBytes(StandardCharsets.UTF_8));
        return msg(op, "key", publicKey(key), "proof", Base64.getEncoder().encodeToString(sig.sign()), "lane", lane, "session", session);
    }
    public JSONObject open(KeyPair key, String lane, String session) throws Exception {
        JSONObject reply = request(signed(key, "open", lane, session));
        if (!reply.getString("op").equals((lane.equals("control") || lane.equals("resume")) ? "status" : "ok")) throw new IOException("Channel rejected");
        socket.setSoTimeout(lane.equals("files") ? 300000 : 12000);
        return reply;
    }
    /** Older PCs can hold the previous screen socket until their next capture tick. */
    public static Link openLane(Callable<Link> dial, KeyPair key, String lane, String session) throws Exception {
        for (int attempt = 0; ; attempt++) {
            Link link = dial.call();
            try {
                link.open(key, lane, session);
                return link;
            } catch (Exception e) {
                try { link.abort(); } catch (IOException ignored) { }
                if (!lane.equals("screen") || !(e instanceof Rejected) ||
                        !"Channel busy".equals(e.getMessage()) || attempt >= 3) throw e;
                Thread.sleep(150L << attempt);
            }
        }
    }

    public byte[] frame(int max) throws IOException {
        int size = in.readInt();
        if (size <= 0 || size > max) throw new IOException("Invalid frame length");
        byte[] buf = new byte[size]; in.readFully(buf); return buf;
    }
    public void send(JSONObject m) throws IOException {
        byte[] buf = m.toString().getBytes(StandardCharsets.UTF_8);
        if (buf.length > 128 * 1024) throw new IOException("Message too large");
        byte[] frame = new byte[Integer.BYTES + buf.length];
        putLength(frame, buf.length);
        System.arraycopy(buf, 0, frame, Integer.BYTES, buf.length);
        out.write(frame); out.flush();
    }
    private static void putLength(byte[] frame, int length) {
        frame[0] = (byte)(length >>> 24);
        frame[1] = (byte)(length >>> 16);
        frame[2] = (byte)(length >>> 8);
        frame[3] = (byte)length;
    }
    public static final class Rejected extends IOException {
        public Rejected(String message) { super(message); }
    }
    public JSONObject read() throws Exception {
        JSONObject result = new JSONObject(new String(frame(128 * 1024), StandardCharsets.UTF_8));
        if (result.getString("op").equals("error")) throw new Rejected(result.optString("message", "PC rejected request"));
        return result;
    }
    public JSONObject request(JSONObject message) throws Exception { send(message); return read(); }
    public record Picture(JSONObject header, byte[] jpeg) { }

    public record VideoPacket(JSONObject header, byte[] bytes) {}
    public void startVideo(int monitor, int fps, int window) throws Exception {
        send(msg("video", "monitor", monitor, "fps", fps, "window", window));
    }
    public VideoPacket videoPacket(int sequence) throws Exception {
        JSONObject h = read();
        if (h.getInt("seq") != sequence) throw new IOException("Unexpected video sequence");
        if (h.getString("op").equals("paused")) return new VideoPacket(h, null);
        int width = h.getInt("width"), height = h.getInt("height"), index = h.getInt("monitor");
        if (!h.getString("op").equals("video") || index < 0 || index >= h.getJSONArray("monitors").length()
            || width < 2 || width > 1280 || height < 2 || height > 1280 || ((width|height)&1) != 0)
            throw new IOException("Invalid video format");
        return new VideoPacket(h, h.optBoolean("same") ? null : frame(2 * 1024 * 1024));
    }
    public void videoAck(int sequence, boolean compact) throws Exception {
        var ack = msg("videoAck", "seq", sequence);
        if (compact) ack.put("compact", true);
        send(ack);
    }

    // Only advertise a reusable picture while this channel still owns the matching decoded image.
    public Picture picture(int monitor, boolean low, int edge, boolean reuse) throws Exception {
        JSONObject header = request(msg("frame", "monitor", monitor, "low", low, "edge", edge,
            "screenV2", true, "reuse", reuse));
        String op = header.getString("op");
        if (op.equals("paused")) return new Picture(header, null);
        if (!op.equals("frame")) throw new IOException("Unexpected screen reply");
        int actual = header.getInt("monitor");
        if (actual < 0 || actual >= header.getJSONArray("monitors").length()) throw new IOException("Invalid monitor");
        if (header.optBoolean("same")) {
            if (!reuse || actual != monitor) throw new IOException("Missing previous desktop picture");
            return new Picture(header, null);
        }
        return new Picture(header, frame(2 * 1024 * 1024));
    }

    @Override public void close() throws IOException { socket.close(); }
    /** Interrupt a blocked read or write, including one inside a nested relay TLS stream. */
    public void abort() throws IOException { transport.close(); }

    public interface Progress { void update(long bytes, long total) throws IOException; }
    public interface Metadata { void record(String name, String sha, long size) throws IOException; }
    public static final class Conflict extends IOException { public Conflict() { super("File already exists"); } }

    public long upload(InputStream source, String name, long size, String sha, boolean replace, Progress progress) throws Exception {
        JSONObject r = request(msg("put", "name", name, "size", size, "sha", sha, "overwrite", replace));
        if (r.getString("op").equals("conflict")) throw new Conflict();
        if (r.getString("op").equals("done") && sha.equals(r.getString("sha"))) { progress.update(size, size); return size; }
        if (!r.getString("op").equals("ready")) throw new IOException("Upload rejected");
        long offset = r.getLong("offset");
        if (offset < 0 || offset > size) throw new IOException("Invalid resume offset");
        for (long left = offset; left > 0;) {
            long n = source.skip(left);
            if (n == 0) { if (source.read() < 0) throw new EOFException(); n = 1; }
            left -= n;
        }
        progress.update(offset, size);
        byte[] buf = new byte[Integer.BYTES + CHUNK];
        for (long pos = offset; pos < size;) {
            int n = source.read(buf, Integer.BYTES, (int)Math.min(size - pos, CHUNK));
            if (n < 1) throw new EOFException("Source file changed");
            putLength(buf, n);
            out.write(buf, 0, Integer.BYTES + n); pos += n; progress.update(pos, size);
        }
        out.flush(); r = read();
        if (!r.getString("op").equals("done") || !sha.equals(r.getString("sha"))) throw new IOException("PC did not verify the file");
        return offset;
    }
    public long download(File partial, String id, String savedSha, Metadata metadata, Progress progress) throws Exception {
        JSONObject r = request(msg("get", "id", id, "sha", savedSha, "offset", partial.length()));
        if (!r.getString("op").equals("data")) throw new IOException("Download unavailable");
        long offset = r.getLong("offset"), size = r.getLong("size");
        if (size < 0 || offset < 0 || offset > size || (offset != 0 && (offset != partial.length() || !savedSha.equals(r.getString("sha")))))
            throw new IOException("Invalid resume offset");
        try (RandomAccessFile file = new RandomAccessFile(partial, "rw")) {
            file.setLength(offset); file.seek(offset); metadata.record(r.getString("name"), r.getString("sha"), size);
            progress.update(offset, size);
            for (long pos = offset; pos < size;) {
                byte[] chunk = frame((int)Math.min(CHUNK, size - pos));
                file.write(chunk); pos += chunk.length; progress.update(pos, size);
            }
            file.getFD().sync();
            try (FileInputStream src = new FileInputStream(partial)) {
                if (!digest(src).equals(r.getString("sha"))) { file.setLength(0); throw new IOException("SHA-256 mismatch"); }
            }
        }
        return offset;
    }
}

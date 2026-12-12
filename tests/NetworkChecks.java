import dev.lex.remote.Link;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.spec.ECGenParameterSpec;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static dev.lex.remote.Link.msg;

public class NetworkChecks {
    static Process host;
    static BufferedReader replies;
    static PrintWriter commands;
    static KeyPair key;
    static int local, direct, relay;
    static final String lanAddress = System.getenv().getOrDefault("LEX_TEST_LAN","127.0.0.1");
    static String pin, ticket;
    static Path dir;
    static long size;
    static void check(boolean value, String problem) { if (!value) throw new AssertionError(problem); }
    interface Call { void run() throws Exception; }
    static void rejected(Call action) throws Exception {
        try { action.run(); } catch (IOException | GeneralSecurityException expected) { return; }
        throw new AssertionError("Expected rejection");
    }
    static JSONObject owner(String op, Object... kv) throws Exception {
        commands.println(msg(op,kv)); String line = replies.readLine();
        if (line == null) throw new EOFException("Fixture stopped");
        return new JSONObject(line);
    }
    static void inactive() throws Exception {
        for (int i=0; i<60; i++) { if (!owner("stats").getBoolean("active")) return; Thread.sleep(50); }
        throw new AssertionError("Session remained active");
    }
    static Link tls(int port, String fingerprint, String route, boolean pairing) throws Exception {
        String hostname = port == local ? lanAddress : "localhost";
        Socket s = new Socket(); s.connect(new InetSocketAddress(hostname, port), 3000);
        return Link.connect(s, hostname, port, fingerprint, route, pairing);
    }
    static Link lane(int port, String route, String type, String session) throws Exception {
        Link link = tls(port, pin, route, false);
        try { link.open(key, type, session); return link; } catch (Exception e) { link.close(); throw e; }
    }
    static class Control implements AutoCloseable {
        final Link wire;
        final String id;
        final int port;
        final String route;
        final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
        final AtomicInteger duringTransfer = new AtomicInteger();
        final AtomicLong maxInputMs = new AtomicLong();
        final List<Long> inputSamplesMs = new CopyOnWriteArrayList<>();
        final JSONObject profile;
        volatile boolean transferring;
        Control(int port, String route) throws Exception {
            this.port=port; this.route=route; wire=tls(port,pin,route,false);
            try { profile=wire.open(key,"control",""); } catch(Exception e) { wire.close(); throw e; }
            id=profile.getString("session");
            timer.scheduleWithFixedDelay(() -> {
                try {
                    if (transferring) moveDuringTransfer();
                    else send(msg("ping"));
                } catch(Exception ignored) { }
            }, 100, 150, TimeUnit.MILLISECONDS);
        }
        synchronized JSONObject send(JSONObject m) throws Exception { return wire.request(m); }
        void moveDuringTransfer() throws IOException {
            long start=System.nanoTime();
            try { check(send(msg("move","x",1,"y",0)).getString("op").equals("ok"),"input acknowledgement"); }
            catch(Exception e) { throw new IOException(e); }
            if(transferring) {
                duringTransfer.incrementAndGet();
                var ms=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-start);
                maxInputMs.accumulateAndGet(ms,Math::max);
                inputSamplesMs.add(ms);
            }
        }
        Link lane(String type) throws Exception { return NetworkChecks.lane(port, route, type, id); }
        public void close() throws IOException { timer.shutdownNow(); wire.close(); }
    }
    static void discovery() throws Exception {
        try (DatagramSocket udp=new DatagramSocket()) {
            udp.setSoTimeout(2000);
            byte[] q="LEX DISCOVER 1".getBytes(StandardCharsets.US_ASCII);
            udp.setBroadcast(true);
            udp.send(new DatagramPacket(q,q.length,InetAddress.getByName(System.getenv().getOrDefault("LEX_TEST_DISCOVERY", lanAddress)),47830));
            DatagramPacket packet=new DatagramPacket(new byte[4096],4096); udp.receive(packet);
            JSONObject reply=new JSONObject(new String(packet.getData(),0,packet.getLength(),StandardCharsets.UTF_8));
            check(reply.getInt("v")==1 && reply.getInt("port")==47831, "discovery response");
        }
    }
    static void pair(boolean pc, boolean phone) throws Exception {
        owner("pairing");
        try(Link l=tls(local,null,null,true)) {
            String code=l.beginPair(key,"Test phone");
            String displayed="";
            for(int i=0;i<40;i++){ displayed=owner("stats").getString("code"); if(code.equals(displayed))break; Thread.sleep(25); }
            check(code.equals(displayed),"pairing codes differ");
            owner("approve","allow",pc);
            if (pc && phone) l.finishPair(true); else rejected(() -> l.finishPair(phone));
        }
        check(owner("stats").getInt("peers")==((pc && phone)?1:0), "two approvals required");
    }
    static String digest(Path path) throws Exception { try(InputStream in=Files.newInputStream(path)) { return Link.digest(in); } }
    static void source(Path path) throws Exception {
        byte[] block=new byte[Link.CHUNK]; new Random(2732).nextBytes(block);
        try(var out=new BufferedOutputStream(Files.newOutputStream(path))) {
            for(long pos=0;pos<size;pos+=block.length) {
                java.nio.ByteBuffer.wrap(block).putLong(pos);
                out.write(block,0,(int)Math.min(size-pos,block.length));
            }
        }
    }
    static String fileId(Control c, String name) throws Exception {
        try(Link l=c.lane("files")) {
            JSONArray a=l.request(msg("list")).getJSONArray("items");
            for(int i=0;i<a.length();i++) if(name.equals(a.getJSONObject(i).getString("name")))return a.getJSONObject(i).getString("id");
            throw new AssertionError("Missing shared file "+name);
        }
    }
    static class InterruptedTransfer extends IOException { }
    static void benchmarkUploads() throws Exception {
        pair(true,true);
        owner("grant","permissions",3,"internet",false);
        Path input=dir.resolve("source.bin");
        source(input);
        String sha=digest(input);
        List<Double> seconds=new ArrayList<>();
        List<Long> rtts=new ArrayList<>();
        try(Control control=new Control(local,null)) {
            for(int trial=0;trial<=5;trial++) {
                String name="trial-"+trial+".bin";
                control.inputSamplesMs.clear();
                long start;
                double elapsed;
                try(Link data=control.lane("files"); InputStream src=Files.newInputStream(input)) {
                    start=System.nanoTime();
                    long offset=data.upload(src,name,size,sha,false,(sent,total)->control.transferring=sent>0 && sent<total);
                    elapsed=(System.nanoTime()-start)/1e9;
                    check(offset==0,"expected fresh upload");
                }
                Path received=dir.resolve("received").resolve(name);
                check(digest(received).equals(sha),"destination hash");
                Files.delete(received);
                if(trial>0) {
                    seconds.add(elapsed);
                    rtts.addAll(control.inputSamplesMs);
                    System.out.printf(Locale.ROOT,"Trial %d: %.3f s, %.1f MiB/s, %d mouse acknowledgements%n",
                        trial,elapsed,size/1048576.0/elapsed,control.inputSamplesMs.size());
                }
            }
        }
        Collections.sort(seconds);
        Collections.sort(rtts);
        check(!rtts.isEmpty(),"no mouse responses during uploads; increase --mib");
        System.out.printf(Locale.ROOT,"Median %.3f s, %.1f MiB/s, %d mouse RTTs, p95 %d ms, max %d ms%n",
            seconds.get(2),size/1048576.0/seconds.get(2),rtts.size(),rtts.get((int)Math.ceil(.95*rtts.size())-1),rtts.get(rtts.size()-1));
    }
    static void checkPictures(Control control, Link screen) throws Exception {
        check(control.profile.optBoolean("screenV2") && control.profile.optBoolean("presenter"), "capabilities");
        var first = screen.picture(0, false, 960, true);
        check(first.jpeg().length == 131072, "initial picture");
        int x = first.header().getJSONObject("pointer").getInt("x");
        for (int i = 0; i < 9; i++) {
            var still = screen.picture(0, false, 960, true);
            int next = still.header().getJSONObject("pointer").getInt("x");
            check(still.jpeg() == null && still.header().getBoolean("same") && next > x, "cursor-only update");
            x = next;
        }
        owner("changePicture");
        var changed = screen.picture(0, false, 960, true);
        check(changed.jpeg()[7] == 1, "changed image lost");
        check(screen.picture(0, false, 960, false).jpeg() != null, "explicit refresh");
        check(screen.picture(1, false, 960, true).jpeg() != null, "monitor change");
        check(screen.picture(1, false, 1920, true).header().getInt("edge") == 1920, "detail profile");
        var bounded = screen.picture(1, false, 99999, true);
        check(bounded.header().getInt("edge") == 1280 && bounded.jpeg() != null, "profile change and bounds");
        var low = screen.picture(1, true, 1920, true);
        check(low.header().getInt("edge") == 640 && low.jpeg()[3] == 1, "low data override");
        owner("pauseScreen","paused",true);
        int captures=owner("stats").getInt("captures");
        var paused=screen.picture(1, true, 640, true);
        check(paused.header().getString("op").equals("paused") && paused.jpeg()==null, "privacy pause");
        check(captures==owner("stats").getInt("captures"),"capture while paused");
        check(control.send(msg("ping")).getString("op").equals("status"),"pause ended control");
        owner("pauseScreen","paused",false);
        check(screen.picture(1, true, 640, true).jpeg()!=null, "missing fresh picture on resume");
        System.out.println("PASS relay screen: 1 full 128 KiB picture + 9 cursor-only updates, changed image, forced refresh, profile bounds, monitor switch and owner pause/resume");
    }
    static void run() throws Exception {
        discovery();
        rejected(() -> { try (Link l=tls(local, "0".repeat(64),null,false)) { l.open(key,"control",""); } });
        rejected(() -> { try (Link l=tls(local,pin,null,false)) { l.open(key,"control",""); } });
        owner("pairing");
        rejected(() -> { try (Link l=tls(direct,pin,null,true)) { l.beginPair(key,"Remote"); } });
        pair(false,true); pair(true,false); pair(true,true);
        System.out.println("PASS UDP discovery, certificate pin, off-LAN pairing denial, first local pairing and both consent decisions");
        rejected(() -> { try(Control c=new Control(direct,null)) {} });
        try(Control restricted=new Control(local,null)) { rejected(()->restricted.send(msg("clipGet"))); }
        inactive();
        owner("grant","permissions",8,"internet",false);
        try(Control restricted=new Control(local,null)) {
            try(Link screen=restricted.lane("screen")) {
                screen.request(msg("frame","monitor",0,"low",false)); screen.frame(65536);
            }
            rejected(()->restricted.send(msg("point","monitor",0,"x",5000,"y",5000)));
        }
        inactive(); owner("grant","permissions",1,"internet",false);
        Path source=dir.resolve("source.bin"); source(source); String sha=digest(source);
        Files.writeString(dir.resolve("shared/offer.txt"),"from PC");
        try(Control c=new Control(local,null)) {
            check(c.profile.getString("route").equals("Local"),"local label");
            c.send(msg("move","x",19,"y",-7)); c.send(msg("text","text","हिन्दी 🖱 café"));
            JSONObject state=owner("stats");
            check(state.getInt("x")==19 && state.getInt("y")==-7 && state.getString("text").equals("हिन्दी 🖱 café"),"input delivery");
            rejected(() -> {try(Link l=c.lane("files")){}});
            rejected(() -> {try(Link l=c.lane("screen")){}});
            check(owner("drop").getInt("offered")==0, "PC offered a file without permission");
            owner("grant","permissions",15,"internet",true);
            check(owner("drop","changed",true).getString("reason").contains("Recipient changed"), "recipient changed while picking");
            check(c.send(msg("ping")).getJSONArray("offers").length()==0, "offer leaked to another recipient");
            rejected(() -> {try(Link l=lane(local,null,"files","stale-session")){}});
            ticket=c.send(msg("ping")).getString("ticket"); check(ticket.length()==64,"remote provisioning");
            c.send(msg("button","button","left","down",true)); c.send(msg("key","key","Ctrl","down",true));
            String sharedText="https://example.org/a?q=résumé";
            c.send(msg("clipSet","text",sharedText));
            check(c.send(msg("clipGet")).getString("text").equals(sharedText),"shared link clipboard");
            c.transferring=true;
            try(Link l=c.lane("files"); InputStream in=Files.newInputStream(source)) {
                try {
                    l.upload(in,"large.bin",size,sha,false,(position,total)->{if(position>=size/4)throw new InterruptedTransfer();});
                    throw new AssertionError("Missing interruption");
                } catch (InterruptedTransfer expected) { }
            }
        }
        inactive();
        JSONObject state=owner("stats");
        check(!state.getBoolean("heldKey") && !state.getBoolean("heldButton") && state.getInt("released")>0, "held input cleanup");
        System.out.println("PASS Unicode input delivery, permission and recipient checks, clipboard link round trip and disconnect releases held input in desktop adapter");
        try(Control c=new Control(local,null); Link l=c.lane("files"); InputStream in=Files.newInputStream(source)) {
            var probed=new AtomicBoolean();
            long resumed=l.upload(in,"large.bin",size,sha,false,(position,total)->{
                c.transferring=position>0 && position<total;
                if(position>=total/2 && position<total && probed.compareAndSet(false,true)) c.moveDuringTransfer();
            });
            check(resumed>0 && resumed<size, "upload restarted from zero");
            check(digest(dir.resolve("received/large.bin")).equals(sha),"receiver digest");
            check(c.duringTransfer.get()>0,"input never acknowledged during transfer");
            System.out.println("PASS upload "+size+" bytes, resumed at "+resumed+", SHA-256 "+sha+
                ", "+c.duringTransfer+" input acknowledgements during payload, max "+c.maxInputMs+" ms");
            try(Link conflict=c.lane("files")) {
                check(conflict.request(msg("put","name","large.bin","size",3,"sha","0".repeat(64))).getString("op").equals("conflict"),"overwrite prompt");
            }
            try(Link invalid=c.lane("files")){
                rejected(()->invalid.request(msg("put","name","../escape","size",3,"sha","0".repeat(64))));
            }
            byte[] replacement="approved replacement".getBytes(StandardCharsets.UTF_8);
            String newSha=Link.digest(new ByteArrayInputStream(replacement));
            Files.writeString(dir.resolve("received/replace.txt"),"old");
            try(Link replace=c.lane("files")){
                replace.upload(new ByteArrayInputStream(replacement),"replace.txt",replacement.length,newSha,true,(pos,n)->{});
                check(digest(dir.resolve("received/replace.txt")).equals(newSha),"confirmed overwrite");
            }
            try(Link paused=c.lane("files")){
                paused.request(msg("put","name","paused.txt","size",42,"sha","0".repeat(64)));
                owner("pauseFiles"); rejected(paused::read);
                check(c.send(msg("ping")).getString("op").equals("status"),"file cancel disrupted input lane");
            }
            try(Link invalid=c.lane("files")){
                JSONObject ready=invalid.request(msg("put","name","corrupt.bin","size",0,"sha","0".repeat(64)));
                check(ready.getString("op").equals("ready"),"corrupt setup"); rejected(invalid::read);
                check(!Files.exists(dir.resolve("received/corrupt.bin")), "published corrupt payload");
            }
            // A partial left by an earlier session must have its existing bytes verified too.
            String name="bad-prefix.bin";
            byte[] payload=new byte[2*Link.CHUNK];
            String wanted=Link.digest(new ByteArrayInputStream(payload));
            String peer=Base64.getEncoder().encodeToString(key.getPublic().getEncoded());
            String identity=String.join("\n",peer,name,Integer.toString(payload.length),wanted);
            String partName=Link.digest(new ByteArrayInputStream(identity.getBytes(StandardCharsets.UTF_8)))+".part";
            Path partial=dir.resolve("received/.lex-partials").resolve(partName);
            Files.write(partial,new byte[]{1,2,3,4});
            try(Link invalid=c.lane("files")){
                rejected(()->invalid.upload(new ByteArrayInputStream(payload),name,payload.length,wanted,false,(pos,n)->{}));
            }
            check(!Files.exists(dir.resolve("received").resolve(name)) && Files.size(partial)==0,"accepted a corrupted resume prefix");
            check(owner("drop").getInt("offered")==1, "duplicate offers from one selection");
            var offers=c.send(msg("ping")).getJSONArray("offers");
            check(offers.length()==1 && offers.getJSONObject(0).getString("id").equals(fileId(c,"offer.txt")),"dropped file not offered");
            try(Link ack=c.lane("files")) { ack.request(msg("received","delivery",offers.getJSONObject(0).getString("delivery"))); }
            check(c.send(msg("ping")).getJSONArray("offers").length()==0,"delivery receipt");
            owner("disconnect"); inactive();
        }
        Files.move(dir.resolve("received/large.bin"),dir.resolve("shared/large.bin"));
        try(Control c=new Control(direct,null)){
            check(c.profile.getString("route").equals("Direct"),"direct route label");
            c.send(msg("key","key","Shift","down",true)); c.timer.shutdownNow();
            Thread.sleep(10400); inactive(); check(!owner("stats").getBoolean("heldKey"),"idle watchdog");
        }
        System.out.println("PASS overwrite conflict, corrupt-file and path rejection, dropped-file receipt, owner disconnect, direct route and silent-link watchdog");
        try(Control c=new Control(relay,ticket)){
            check(c.profile.getString("route").equals("Relayed"),"forced relay label");
            try(Link abandoned=c.lane("files")) {
                abandoned.request(msg("put","name","interrupted.bin","size",64,"sha","0".repeat(64)));
                var waiting=CompletableFuture.supplyAsync(()->{
                    try { abandoned.read(); return false; } catch(Exception closed) { return true; }
                });
                abandoned.abort();
                check(waiting.get(3,TimeUnit.SECONDS),"cancel did not interrupt the relay file read");
                check(c.send(msg("ping")).getString("op").equals("status"),"cancel ended remote control");
            }
            try(Link screen=c.lane("screen")){
                var frame=screen.request(msg("frame","monitor",1,"low",true));
                check(frame.getJSONArray("monitors").length()==2 && Arrays.equals(screen.frame(65536),new byte[]{-1,-40,1,1,-1,-39}),"screen lane");
                // A legacy phone must always receive image bytes, even for identical requests.
                screen.request(msg("frame","monitor",1,"low",true));
                check(screen.frame(65536).length == 6, "legacy screen compatibility");
                checkPictures(c,screen);
            }
            c.send(msg("point","monitor",1,"x",2400,"y",3000)); check(owner("stats").getInt("clicks")==1,"screen click");
            c.send(msg("point","monitor",1,"x",7500,"y",4800,"button","right"));
            check(owner("stats").getString("button").equals("right"),"screen right-click");
            var id=fileId(c,"large.bin"); var part=dir.resolve("phone.part").toFile();
            try(Link get=c.lane("files")){
                try { get.download(part,id,"",(name,digest,n)->check(digest.equals(sha),"source digest"),(pos,n)->{if(pos>=size/4)throw new InterruptedTransfer();});
                    throw new AssertionError("Missing interruption");
                } catch(InterruptedTransfer expected) { }
            }
            try(Link get=c.lane("files")){
                c.transferring=true;
                long resumed=get.download(part,id,sha,(name,digest,n)->{},(pos,n)->{});
                check(resumed>0 && resumed<size && digest(part.toPath()).equals(sha), "download resume/integrity");
                c.transferring=false;
                System.out.println("PASS forced relay, screen metadata/frame and normalized click via adapter; retrieved "+size+" bytes, resumed at "+resumed+", SHA-256 "+sha);
            }
            try(Link viewer=c.lane("screen"); Link active=c.lane("files")){
                check(viewer.picture(1,false,960,true).jpeg()!=null, "new screen lane reused prior image");
                active.request(msg("get","id",id,"sha","","offset",0));
                byte[] first=active.frame(Link.CHUNK);
                owner("revoke"); inactive();
                long buffered=first.length;
                try { while(buffered<size) buffered+=active.frame(Link.CHUNK).length; } catch(IOException expected) {}
                check(buffered<size,"revocation did not stop file stream");
                rejected(()->viewer.picture(1,false,960,true));
                rejected(()->c.send(msg("ping")));
            }
        }
        rejected(()->{try(Control c=new Control(local,null)){}});
        rejected(()->{try(Control c=new Control(direct,null)){}});
        rejected(()->{try(Control c=new Control(relay,ticket)){}});
        System.out.println("PASS live revocation closed screen, control and file stream and denied subsequent local, direct and relay authentication");
    }
    public static void main(String[] args) throws Exception {
        dir=Path.of(args[0]); relay=Integer.parseInt(args[1]); size=Long.parseLong(args[2])*1024*1024;
        var gen=KeyPairGenerator.getInstance("EC"); gen.initialize(new ECGenParameterSpec("secp256r1")); key=gen.generateKeyPair();
        host=new ProcessBuilder("dotnet",args[3],args[0],args[1]).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try {
            replies=host.inputReader(); commands=new PrintWriter(host.getOutputStream(),true);
            JSONObject ready=new JSONObject(replies.readLine()); local=ready.getInt("lan"); direct=ready.getInt("direct"); pin=ready.getString("pin");
            if(args.length>4 && args[4].equals("benchmark")) benchmarkUploads(); else run();
        } finally {
            if(commands!=null)commands.println(msg("exit")); if(!host.waitFor(3,TimeUnit.SECONDS))host.destroyForcibly();
        }
    }
}

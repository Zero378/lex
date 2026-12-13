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
        return Link.openLane(() -> tls(port, pin, route, false), key, type, session);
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
    static void rejectRemoteRing(Control c) throws Exception {
        synchronized(c) {
            c.send(msg("ping","canRing",true));
            check(!owner("ring","session",c.id,"on",true).getBoolean("accepted"),"ring over internet");
        }
    }

    static void checkCompanion() throws Exception {
        String first;
        try(Link c=tls(local,pin,null,false)) {
            var profile=c.open(key,"control","");
            check(profile.getBoolean("phoneV1") && profile.getBoolean("mediaV1"),"companion capabilities");
            first=profile.getString("session");
            check(!owner("ring","session",first,"on",true).getBoolean("accepted"),"ring without consent");
            var ping=msg("ping","battery",84,"charging",true,"canRing",true);
            c.request(ping);
            var phone=owner("stats").getJSONObject("phone");
            check(phone.getInt("battery")==84 && phone.getBoolean("charging"),"phone status");
            check(owner("ring","session",first,"on",true).getBoolean("accepted") && c.request(ping).getBoolean("ring"),"ring request");
            check(owner("ring","session",first,"on",false).getBoolean("accepted") && !c.request(ping).getBoolean("ring"),"PC stop");
            owner("ring","session",first,"on",true);
            check(!c.request(msg("ping","battery",101)).getBoolean("ring"),"ring after opt-out");
            check(owner("stats").getJSONObject("phone").isNull("battery"),"invalid battery retained");
            rejected(()->{try(Link denied=lane(local,null,"media",first)){}});
            c.send(msg("bye"));
        }
        inactive();
        check(owner("stats").isNull("phone"),"phone status survived disconnect");
        owner("grant","permissions",16,"internet",false);
        try(Link c=tls(local,pin,null,false)) {
            String id=c.open(key,"control","").getString("session");
            c.request(msg("ping","canRing",true));
            check(!owner("ring","session",first,"on",true).getBoolean("accepted"),"ring reached replacement session");
            try(Link media=lane(local,null,"media",id)) {
                var track=media.request(msg("nowPlaying")).getJSONObject("track");
                check(track.getString("title").equals("Étude 🎵"),"media title");
                var seek=msg("seek","id","a","positionMs",30000);
                check(!media.request(seek).getBoolean("applied"),"seek without input permission");
                owner("grant","permissions",17,"internet",false);
                check(!media.request(msg("seek","id","a","positionMs",120001)).getBoolean("applied"),"seek beyond end");
                check(media.request(seek).getBoolean("applied"),"seek failed");
                check(media.request(msg("nowPlaying")).getJSONObject("track").getLong("positionMs")==30000,"seek position");
                owner("track","id","b");
                check(!media.request(seek).getBoolean("applied"),"stale seek moved replacement track");
                owner("track","id","");
                check(media.request(msg("nowPlaying")).isNull("track"),"stale track after player closed");
                owner("track","id","a");
                owner("grant","permissions",1,"internet",false);
                rejected(()->media.request(msg("nowPlaying")));
            }
        }
        inactive();
        System.out.println("PASS opt-in phone status, local ringing and stop, session isolation, media permission, seek bounds and stale tracks");
    }
    static void checkRecovery() throws Exception {
        String lost;
        try(Control first = new Control(local,null)) {
            check(first.profile.getBoolean("resumeV1"),"missing recovery capability");
            first.send(msg("key","key","Ctrl","down",true));
            lost = first.id;
            first.wire.abort();
        }
        inactive();
        check(!owner("stats").getBoolean("heldKey"),"input survived connection loss");
        try(Link next=tls(local,pin,null,false)) {
            var recovered=next.open(key,"resume",lost);
            String fresh=recovered.getString("session");
            check(!lost.equals(fresh),"session token reused");
            final String expired=lost;
            rejected(()->{try(Link stale=lane(local,null,"resume",expired)){}});
            check(next.request(msg("ping")).getString("op").equals("status"),"stale resume displaced session");
            owner("disconnect"); inactive();
            rejected(()->{try(Link blocked=lane(local,null,"resume",fresh)){}});
        }
        try(Control another=new Control(local,null)) {
            lost=another.id;
            another.wire.abort();
        }
        inactive(); owner("disconnect");
        final String canceled=lost;
        rejected(()->{try(Link blocked=lane(local,null,"resume",canceled)){}});
        // A network change can leave the old TCP connection open on the PC.
        try(Control halfOpen=new Control(local,null); Link replacement=tls(local,pin,null,false)) {
            halfOpen.send(msg("button","button","left","down",true));
            String fresh=replacement.open(key,"resume",halfOpen.id).getString("session");
            rejected(()->halfOpen.send(msg("ping")));
            check(!owner("stats").getBoolean("heldButton"),"held drag survived socket replacement");
            replacement.send(msg("bye"));
            inactive();
            rejected(()->{try(Link blocked=lane(local,null,"resume",fresh)){}});
        }
        System.out.println("PASS signed recovery, half-open replacement, held input cleanup, fresh IDs, stale replay, explicit exit and owner disconnect");
    }

    static JSONObject browse(Control c, int start, String query, String order, boolean refresh) throws Exception {
        try(Link l=c.lane("files")) {
            return l.request(msg("browse","start",start,"query",query,"order",order,"refresh",refresh));
        }
    }

    static void checkBrowsing(Control c) throws Exception {
        var root=dir.resolve("shared");
        var paths=new ArrayList<Path>();
        for(int i=0;i<10000;i++) {
            var path=root.resolve("Page-"+(10000+i)+".txt");
            Files.write(path,new byte[i%300]);
            paths.add(path);
        }
        try {
            long start=System.nanoTime();
            var first=browse(c,0,"page-","Name",true);
            long firstMs=(System.nanoTime()-start)/1000000;
            check(first.getInt("total")==10000 && first.getInt("next")==48 &&
                first.getJSONArray("items").length()==48,"unbounded initial page");
            var last=browse(c,9984,"page-","Name",false);
            check(last.getJSONArray("items").length()==16 && last.getInt("next")==-1,"wrong final page");
            var sorted=browse(c,0,"PAGE-","Large",false);
            check(sorted.getJSONArray("items").getJSONObject(0).getLong("size")==299,"global sort");
            var found=browse(c,0,"-19999.","Small",false);
            check(found.getInt("total")==1,"filtered page");
            String id=found.getJSONArray("items").getJSONObject(0).getString("id");
            var copy=dir.resolve("last-file.bin");
            try(Link download=c.lane("files")) {
                download.download(copy.toFile(),id,"",(name,hash,length)->{},(pos,total)->{});
            }
            check(Files.mismatch(copy,paths.get(9999))==-1,"wrong file in final page");
            owner("share","enabled",false);
            rejected(()->{try(Link stale=c.lane("files")) {stale.request(msg("get","id",id));}});
            check(browse(c,0,"page-","Name",false).getInt("total")==0,"removed share retained in snapshot");
            owner("share","enabled",true);
            check(browse(c,0,"page-","Name",false).getInt("total")==10000,"share change not detected");
            Files.delete(paths.get(9999));
            rejected(()->{try(Link stale=c.lane("files")) {stale.request(msg("get","id",id));}});
            if(!System.getProperty("os.name").startsWith("Windows")) {
                Files.createSymbolicLink(paths.get(9999),copy);
                rejected(()->{try(Link stale=c.lane("files")) {stale.request(msg("get","id",id));}});
                Files.delete(paths.get(9999));
            }
            rejected(()->browse(c,-1,"page-","Name",false));
            rejected(()->browse(c,0,"x".repeat(256),"Name",false));
            rejected(()->browse(c,0,"","unsorted",false));
            check(browse(c,0,"-19999.","Name",true).getInt("total")==0,"stale listing after refresh");
            System.out.println("PASS 10000 files, 48 rows on first page in "+firstMs+" ms, last page retrieval, global sort/search, updated shares and stale IDs");
        } finally { for(var path:paths) Files.deleteIfExists(path); }
    }

    static void writePicture(OutputStream out, JSONObject h, int fps, int frames, int i, byte[] data) throws IOException {
        if (i==1) out.write(java.nio.ByteBuffer.allocate(32).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .putInt(0x46494b44).putShort((short)0).putShort((short)32).putInt(0x30385056)
            .putShort((short)h.getInt("width")).putShort((short)h.getInt("height"))
            .putInt(fps).putInt(1).putInt(frames).putInt(0).array());
        out.write(java.nio.ByteBuffer.allocate(12).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .putInt(data.length).putLong(i-1).array());
        out.write(data);
    }

    static void checkCompact(Link stream, String route, int seq, int window, int originalWidth, long fullBytes) throws Exception {
        long bytes=0;
        int count=0, start=seq;
        try (var out=Files.newOutputStream(dir.resolve(route+"-pip.ivf"))) {
            while(count<60) {
                var packet=stream.videoPacket(++seq);
                var h=packet.header();
                if (h.getInt("width")==512) {
                    var data=packet.bytes();
                    check(data!=null && h.getInt("height")==288 && h.getInt("fps")==60,"bad PiP picture");
                    if (count==0) check((data[0]&1)==0,"PiP needs a keyframe");
                    bytes+=data.length;
                    writePicture(out,h,60,60,++count,data);
                } else check(count==0 && seq<=start+window+1,"missed PiP resize");
                stream.videoAck(seq,count<60);
            }
        }
        start=seq;
        for(;;) {
            var packet=stream.videoPacket(++seq);
            stream.videoAck(seq,false);
            if(packet.header().getInt("width")==originalWidth) {
                check(packet.bytes()!=null && (packet.bytes()[0]&1)==0,"full size needs a keyframe");
                break;
            }
            check(seq<=start+window+1,"did not restore full size");
        }
        check(bytes<fullBytes,"PiP did not reduce payload");
        System.out.printf("PASS %s PiP %d → 512 → %d on one stream, 60-frame payload %d → %d bytes%n",
            route,originalWidth,originalWidth,fullBytes,bytes);
    }

    static void checkVideo(Control c, String route, int fps, int frames, int ackDelayMs) throws Exception {
        if(!"1".equals(System.getenv("LEX_TEST_VIDEO")))return;
        check(c.profile.getBoolean("videoV1"),"missing video capability");
        // Delay acknowledgements independently of reads to model a remote receiver.
        int window=Math.min(8,2+ackDelayMs*fps/1000);
        var delayed=Executors.newSingleThreadScheduledExecutor();
        var pending=new ArrayList<Future<?>>();
        try(Link stream=c.lane("screen");var out=Files.newOutputStream(dir.resolve(route+".ivf"))) {
            stream.startVideo(1,fps,window);
            long start=0, previous=0, bytes=0, fullBytes=0;
            long[] gaps=new long[frames-1];
            int keyframes=0;
            for(int i=1;i<=frames;i++) {
                var packet=stream.videoPacket(i);
                long arrival=System.nanoTime();
                if(i==1) start=arrival;
                else gaps[i-2]=arrival-previous;
                previous=arrival;
                var h=packet.header();
                var data=packet.bytes();
                check(h.getInt("monitor")==1 && data != null,"missing moving picture");
                if((data[0]&1)==0)keyframes++;
                if(i==1) {
                    check(keyframes==1,"missing keyframe");
                    check(h.getInt("fps")==fps,"wrong frame rate");
                    check(h.getInt("width")==((c.port!=local && fps>30)?640:960),"wrong capture preset");
                }
                if(ackDelayMs==0) stream.videoAck(i,false);
                else {
                    final int sequence=i;
                    pending.add(delayed.schedule(()->{ stream.videoAck(sequence,false); return null; },ackDelayMs,TimeUnit.MILLISECONDS));
                }
                bytes+=data.length;
                if (i <= 60) fullBytes += data.length;
                writePicture(out,h,fps,frames,i,data);
                // Exercise the independent input channel and keep the session alive on long runs.
                if(i%fps==15) check(c.send(msg("move","x",1,"y",1)).getString("op").equals("ok"),"input during video");
                if(i%600==0) System.out.printf("%s VP8 %d/%d frames%n",route,i,frames);
            }
            double elapsed=(previous-start)/1e9;
            check(frames<=fps*3 || keyframes>1,"missing periodic keyframe");
            owner("freeze","enabled",true);
            for(var write:pending) write.get(3,TimeUnit.SECONDS);
            Arrays.sort(gaps);
            System.out.printf(Locale.ROOT, "%s frame gaps in ms: median %.2f, p95 %.2f, p99 %.2f, max %.2f, over 50 ms %d%n",
                route,gaps[gaps.length/2]/1e6,gaps[gaps.length*95/100]/1e6,gaps[gaps.length*99/100]/1e6,
                gaps[gaps.length-1]/1e6,Arrays.stream(gaps).filter(g->g>50_000_000L).count());
            System.out.printf(Locale.ROOT,"PASS %s VP8 %d frames, %.1f fps, %d bytes, %d ms ACK delay, %d keyframes, input acknowledged%n",
                route,frames,(frames-1)/elapsed,bytes,ackDelayMs,keyframes);
            int seq=frames;
            for(;;) {
                var pkt=stream.videoPacket(++seq);
                stream.videoAck(seq,false);
                if(pkt.header().optBoolean("same") && pkt.bytes()==null)break;
                check(seq<=frames+window+2,"unchanged video still carries payload");
            }
            owner("pauseScreen","paused",true);
            int pausedAt=seq;
            for(;;) {
                var pkt=stream.videoPacket(++seq);
                stream.videoAck(seq,false);
                if(pkt.header().getString("op").equals("paused"))break;
                check(seq<=pausedAt+window,"video queue exceeded window");
            }
            owner("pauseScreen","paused",false);
            var next=stream.videoPacket(++seq);
            check(next.bytes()!=null && (next.bytes()[0]&1)==0,"resume without fresh video keyframe");
            stream.videoAck(seq,false);
            owner("freeze","enabled",false);
            if(fps==60) checkCompact(stream,route,seq,window,next.header().getInt("width"),fullBytes);
            System.out.println("PASS video idle suppression, bounded backlog, pause and new keyframe over "+route);
        } finally { delayed.shutdownNow(); }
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
        checkCompanion();
        checkRecovery();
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
            rejected(()->{try(Link blocked=lane(direct,null,"resume",c.id)){}});
            check(c.send(msg("ping")).getString("route").equals("Local"),"local session changed route");
            checkBrowsing(c);
            checkVideo(c,"local",60,Integer.getInteger("lex.motionFrames",120),0);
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
            rejectRemoteRing(c);
            c.send(msg("key","key","Shift","down",true)); c.timer.shutdownNow();
            Thread.sleep(10400); inactive(); check(!owner("stats").getBoolean("heldKey"),"idle watchdog");
        }
        System.out.println("PASS overwrite conflict, corrupt-file and path rejection, dropped-file receipt, owner disconnect, direct route and silent-link watchdog");
        String interrupted;
        try(Control network=new Control(direct,null)) {
            interrupted=network.id;
            network.wire.abort();
        }
        inactive();
        try(Link relayed=tls(relay,pin,ticket,false)) {
            check(relayed.open(key,"resume",interrupted).getString("route").equals("Relayed"),"direct to relay recovery");
            relayed.send(msg("bye"));
        }
        inactive();
        System.out.println("PASS authorized direct connection recovered over relay");
        try(Control c=new Control(relay,ticket)){
            check(c.profile.getString("route").equals("Relayed"),"forced relay label");
            rejectRemoteRing(c);
            owner("grant","permissions",31,"internet",true);
            try(Link media=c.lane("media")) {
                check(media.request(msg("nowPlaying")).has("track"),"relay media");
            }
            checkVideo(c,"relay",30,45,0);
            checkVideo(c,"relay-motion",60,Integer.getInteger("lex.motionFrames",240),80);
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
                boolean video="1".equals(System.getenv("LEX_TEST_VIDEO"));
                if(video) {
                    viewer.startVideo(1,30,2);
                    check(viewer.videoPacket(1).bytes()!=null,"no video before revocation");
                    viewer.videoAck(1,false);
                }
                active.request(msg("get","id",id,"sha","","offset",0));
                byte[] first=active.frame(Link.CHUNK);
                owner("revoke"); inactive();
                rejected(()->{try(Link blocked=lane(relay,ticket,"resume",c.id)){} });
                long buffered=first.length;
                try { while(buffered<size) buffered+=active.frame(Link.CHUNK).length; } catch(IOException expected) {}
                check(buffered<size,"revocation did not stop file stream");
                if(video) {
                    // Up to two pre-revocation packets can already be queued on this stream.
                    rejected(()->{ for(int seq=2;seq<=4;seq++) viewer.videoPacket(seq); });
                } else rejected(()->viewer.picture(1,false,960,true));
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

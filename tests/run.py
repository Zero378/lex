#!/usr/bin/env python3
"""Build the portable host and run the production phone transport against it and the TLS relay."""
import argparse
import hashlib
import os
from pathlib import Path
import secrets
import socket
import subprocess as sp
import tempfile
import time
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
JAR_SHA = "3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed"
TLS_SHA = "69bf993353dd86d493b3bf07152aa124a5de0adad92bec11ee77c10f9d78e59b"

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--mib", type=int, default=1024)
    parser.add_argument("--benchmark-upload", action="store_true", help="Measure five verified local uploads after one warmup")
    parser.add_argument("--json-jar", type=Path, help="Use a cached org.json 20240303 JAR")
    parser.add_argument("--tls-jar", type=Path, help="Use a cached Conscrypt 2.10.0 JVM JAR")
    parser.add_argument("--video-lib", type=Path, help="Linux liblexvp8.so built with pc/native/build.sh linux")
    parser.add_argument("--sustained-video", action="store_true",
                        help="Measure frame pacing over 3,600 pictures on both 60 FPS routes")
    args = parser.parse_args()
    if args.mib < 4:
        parser.error("Use at least 4 MiB")
    if args.sustained_video and (not args.video_lib or args.benchmark_upload):
        parser.error("--sustained-video requires --video-lib and cannot run with --benchmark-upload")
    sp.run(["dotnet", "build", str(ROOT / "tests/HostFixture"), "-c", "Release", "-v:q"], check=True)
    fixture = ROOT / "tests/HostFixture/bin/Release/net10.0/HostFixture.dll"
    with tempfile.TemporaryDirectory(prefix="lex-check-") as tmp:
        work = Path(tmp)
        jar = args.json_jar or work / "json.jar"
        if not args.json_jar:
            with urllib.request.urlopen("https://repo.maven.apache.org/maven2/org/json/json/20240303/json-20240303.jar", timeout=30) as r:
                jar.write_bytes(r.read())
        jar = jar.resolve()
        if hashlib.sha256(jar.read_bytes()).hexdigest() != JAR_SHA:
            raise RuntimeError("Unexpected JVM test dependency digest")
        tls_jar = (args.tls_jar or work / "conscrypt.jar").resolve()
        if not args.tls_jar:
            with urllib.request.urlopen("https://repo.maven.apache.org/maven2/org/conscrypt/conscrypt-openjdk-uber/2.10.0/conscrypt-openjdk-uber-2.10.0.jar", timeout=30) as r:
                tls_jar.write_bytes(r.read())
        if hashlib.sha256(tls_jar.read_bytes()).hexdigest() != TLS_SHA:
            raise RuntimeError("Unexpected Conscrypt dependency digest")
        libraries = os.pathsep.join([str(jar), str(tls_jar)])
        def run(cmd, **kwargs):
            return sp.run(cmd, cwd=work, check=True, **kwargs)
        run(["javac", "-encoding", "UTF-8", "-cp", libraries, "-d", ".",
             str(ROOT / "android/app/src/main/java/dev/lex/remote/Link.java"), str(ROOT / "tests/NetworkChecks.java")])
        quiet = {"stdout": sp.DEVNULL, "stderr": sp.DEVNULL}
        run(["openssl","req","-x509","-newkey","rsa:2048","-nodes","-days","1","-subj","/CN=Lex fixture CA",
             "-addext","basicConstraints=critical,CA:TRUE","-keyout","ca.key","-out","ca.pem"], **quiet)
        run(["openssl","req","-newkey","rsa:2048","-nodes","-subj","/CN=localhost","-keyout","leaf.key","-out","leaf.csr"], **quiet)
        (work / "extensions").write_text("subjectAltName=DNS:localhost\nextendedKeyUsage=serverAuth\nbasicConstraints=CA:FALSE\n")
        run(["openssl","x509","-req","-in","leaf.csr","-CA","ca.pem","-CAkey","ca.key","-CAcreateserial","-days","1",
             "-extfile","extensions","-out","leaf.pem"], **quiet)
        run(["keytool","-importcert","-noprompt","-alias","fixture","-keystore","trust.p12","-storepass","fixturepass","-file","ca.pem"], **quiet)
        with socket.socket() as probe:
            probe.bind(("127.0.0.1",0))
            port = probe.getsockname()[1]
        env = dict(os.environ, LEX_RELAY_SECRET=secrets.token_hex(32), SSL_CERT_FILE=str(work/"ca.pem"))
        if args.video_lib:
            codec = args.video_lib.resolve(strict=True)
            assert codec.name == "liblexvp8.so"
            env.update(LEX_TEST_VIDEO="1", LD_LIBRARY_PATH=str(codec.parent))
        import sys
        relay = sp.Popen([sys.executable,str(ROOT/"relay/relay.py"),"--bind","127.0.0.1","--port",str(port),
                          "--cert","leaf.pem","--key","leaf.key"], cwd=work, env=env)
        try:
            for _ in range(80):
                try:
                    with socket.create_connection(("127.0.0.1",port), timeout=0.2): break
                except OSError: time.sleep(.05)
            else: raise RuntimeError("Relay did not start")
            motion = 3600 if args.sustained_video else 0
            options = [f"-Dlex.motionFrames={motion}"] if motion else []
            run(["java", *options, "-Djavax.net.ssl.trustStore="+str(work/"trust.p12"),"-Djavax.net.ssl.trustStorePassword=fixturepass",
                 "-cp",os.pathsep.join([".",libraries]),"NetworkChecks",tmp,str(port),str(args.mib),str(fixture),
                 "benchmark" if args.benchmark_upload else "checks"], env=env, timeout=600)
            if args.video_lib and not args.benchmark_upload:
                for name, count in [("local", motion or 120), ("relay", 45), ("relay-motion", motion or 240),
                                    ("local-pip", 60), ("relay-motion-pip", 60)]:
                    result = run(["ffmpeg", "-v", "error", "-xerror", "-i", name+".ivf", "-f", "framemd5", "-"],
                                 stdout=sp.PIPE, text=True, timeout=120 if motion else 30)
                    frames = [line.split(",")[-1] for line in result.stdout.splitlines() if not line.startswith("#")]
                    assert len(frames) == count and len(set(frames)) > count * 0.9, "Missing or frozen frames"
                    print(f"PASS {name} VP8 decoded {count} frames with {len(set(frames))} distinct pictures")
        finally:
            relay.terminate()
            relay.wait(timeout=5)

if __name__ == "__main__":
    main()

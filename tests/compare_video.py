#!/usr/bin/env python3
"""Compare Lex VP8 with independent JPEGs on the same synthetic motion, using FFmpeg."""
import argparse
from contextlib import chdir
import ctypes as c
from pathlib import Path
import re
import struct
import subprocess
import tempfile

WIDTH, HEIGHT, FPS, COUNT = 960, 540, 60, 120

def encode_vp8(path):
    lib = c.CDLL(str(path.resolve()))
    lib.lex_create.argtypes = [c.c_int] * 4
    lib.lex_create.restype = c.c_void_p
    lib.lex_encode.argtypes = [c.c_void_p, c.c_void_p, c.c_int, c.c_void_p, c.c_int]
    lib.lex_free.argtypes = [c.c_void_p]
    lib.lex_free.restype = None
    pixels = c.create_string_buffer(WIDTH * HEIGHT * 4)
    output = c.create_string_buffer(2 * 1024 * 1024)
    encoder = lib.lex_create(WIDTH, HEIGHT, FPS, 4000)
    if not encoder:
        raise RuntimeError("Encoder unavailable")
    try:
        with open("source.bgrx", "rb") as src, open("video.ivf", "wb") as video:
            video.write(struct.pack("<4sHH4sHHIIII", b"DKIF", 0, 32, b"VP80", WIDTH, HEIGHT, FPS, 1, COUNT, 0))
            for n in range(COUNT):
                if src.readinto(pixels) != len(pixels):
                    raise RuntimeError("Incomplete source")
                size = lib.lex_encode(encoder, pixels, len(pixels), output, len(output))
                if size < 1:
                    raise RuntimeError("Missing moving frame")
                video.write(struct.pack("<IQ", size, n))
                video.write(output[:size])
    finally:
        lib.lex_free(encoder)

def ffmpeg(*args):
    return subprocess.run(["ffmpeg", "-hide_banner", "-nostdin", "-filter_threads", "1", *args],
                          stderr=subprocess.PIPE, text=True, timeout=90, check=True).stderr

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("library", type=Path)
    library = parser.parse_args().library.resolve(strict=True)
    with tempfile.TemporaryDirectory() as folder:
        with chdir(folder):
            dims = f"{WIDTH}x{HEIGHT}"
            ffmpeg("-f", "lavfi", "-i", f"testsrc2=size={dims}:rate={FPS}", "-frames:v", str(COUNT),
                   "-pix_fmt", "bgr0", "-f", "rawvideo", "source.bgrx")
            raw = ["-f", "rawvideo", "-pix_fmt", "bgr0", "-s", dims, "-framerate", str(FPS), "-i", "source.bgrx"]
            encode_vp8(library)
            ffmpeg(*raw, "-c:v", "mjpeg", "-pix_fmt", "yuvj420p", "-q:v", "6", "-f", "mjpeg", "frames.mjpg")
            for name in ["frames.mjpg", "video.ivf"]:
                log = ffmpeg(*raw, "-i", name, "-filter_complex",
                             f"[0:v]format=yuv420p,settb=1/{FPS},setpts=N[ref];"
                             f"[1:v]format=yuv420p,settb=1/{FPS},setpts=N[dec];"
                             "[ref][dec]ssim=stats_file=scores.log",
                             "-fps_mode", "passthrough", "-f", "null", "-")
                assert len(Path("scores.log").read_text().splitlines()) == COUNT
                score = re.search(r"All:([0-9.]+)", log).group(1)
                print(name, Path(name).stat().st_size, "bytes, SSIM", score)

if __name__ == "__main__":
    main()

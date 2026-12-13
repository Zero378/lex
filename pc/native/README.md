# Windows VP8 encoder

Lex uses the VP8 encoder from [libvpx v1.17.0](https://github.com/webmproject/libvpx/tree/6df3ec34557879fff673706f4a1d9fbd0f3a6f0e). The [license](libvpx-LICENSE.txt) and [patent grant](libvpx-PATENTS.txt) are included. The Windows install guide also displays the license.

The x64 Windows build includes `lexvp8.dll`. The .NET single-file host extracts the library in its per-user cache during startup. You can publish the app with the checked-in DLL. No separate codec install or internet service is needed on either device.

## Rebuild the native library

On x86-64 Debian or Ubuntu, install the build dependencies and run the following from the repository root. The script verifies the upstream source archive against its pinned SHA-256 before building. A fresh cache avoids reusing a previous source tree or build configuration.

```sh
sudo apt-get install build-essential curl perl nasm gcc-mingw-w64-x86-64
export LEX_NATIVE_CACHE="$(mktemp -d)"
pc/native/build.sh win
```

For the Linux integration suite and compression comparison, install FFmpeg and use the Linux target. This produces a shared library in the cache and leaves the Windows DLL unchanged.

```sh
sudo apt-get install ffmpeg
export LEX_NATIVE_CACHE="$(mktemp -d)"
pc/native/build.sh linux
python3 tests/compare_video.py "$LEX_NATIVE_CACHE/liblexvp8.so"
python3 tests/run.py --mib 64 --video-lib "$LEX_NATIVE_CACHE/liblexvp8.so"
```

The [test instructions](../../TESTING.md) cover the .NET, Java and Python requirements.

## Encoder contract

A stream owns a single encoder. Supply an even-sized, top-down BGRX image at the negotiated resolution. The wrapper compares it with the last source frame before converting it to I420. A zero result means the pixels were unchanged. A positive result is one VP8 packet. Deliver each packet in order because later frames can depend on it. A negative result terminates the stream. Recreating the encoder starts a new keyframe sequence.

#!/usr/bin/env bash
# Run on x86-64 Linux with make, nasm, perl, gcc and the MinGW-w64 x64 cross compiler.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
version=6df3ec34557879fff673706f4a1d9fbd0f3a6f0e
cache=${LEX_NATIVE_CACHE:-$(mktemp -d)}
mkdir -p "$cache"
cd "$cache"
if ! test -f libvpx.tar.gz; then
  curl -fsSL "https://codeload.github.com/webmproject/libvpx/tar.gz/$version" -o libvpx.tar.gz
fi
echo '073bd6202e4c55c8cb759abbb123aecd4cc8d99f52ba27af790178cfb1108423  libvpx.tar.gz' | sha256sum -c -
if ! test -d libvpx-src; then
  tar -xzf libvpx.tar.gz
  mv "libvpx-$version" libvpx-src
fi
case "${1:-win}" in
  win) export CROSS=x86_64-w64-mingw32-; target=x86_64-win64-gcc; dest="$here/lexvp8.dll"; extra=(-Wl,--no-insert-timestamp -static) ;;
  linux) export CROSS=""; target=x86_64-linux-gcc; dest="$PWD/liblexvp8.so"; extra=(-lpthread -lm) ;;
  *) echo "Specify win or linux" >&2; exit 1 ;;
esac
mkdir -p "${1:-win}"
cd "${1:-win}"
if ! test -f Makefile; then
  ../libvpx-src/configure --target="$target" --enable-pic --enable-realtime-only --disable-vp9 --disable-vp8-decoder \
    --disable-examples --disable-tools --disable-unit-tests --disable-docs --disable-webm-io --disable-libyuv \
    --disable-debug --disable-install-docs
fi
make -j4 libvpx.a
"${CROSS}gcc" -Wall -O3 -fPIC -shared -s -I../libvpx-src -I. "$here/encoder.c" libvpx.a "${extra[@]}" -o "$dest"
echo "Built $dest"

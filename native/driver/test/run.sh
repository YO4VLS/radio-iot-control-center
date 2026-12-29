#!/usr/bin/env bash
# Host tests of the RTL-SDR stream, with a simulated USB. Needs gcc and a JDK (JAVA_HOME) for jni.h.
set -euo pipefail
cd "$(dirname "$0")"
: "${JAVA_HOME:?Set JAVA_HOME to a JDK}"
B="$(mktemp -d)"; trap 'rm -rf "$B"' EXIT
I=(-I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" -I../rtl/include -I../libusb/libusb)
for s in thread address,undefined; do
  gcc -g -O1 -Wall -Wextra -Wno-sign-compare -D_GNU_SOURCE "-fsanitize=$s" -pthread "${I[@]}" iq_ring_test.c -o "$B/ring"
  gcc -g -O1 -Wall -Wextra -Wno-sign-compare -D_GNU_SOURCE "-fsanitize=$s" -pthread "${I[@]}" rtl_stream_test.c -o "$B/stream"
  "$B/ring"; "$B/stream"
done

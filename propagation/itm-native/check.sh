#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
sha256sum --quiet -c upstream.sha256
mkdir -p build
cp -r upstream/{src,include} build/
sed -i 's|\\|/|g' build/src/*.cpp
sed -i 's/ __declspec(dllexport)//' build/include/itm.h
g++ -std=c++17 -fsanitize=address,undefined -fno-sanitize-recover=all -no-pie -Ibuild/include build/src/*.cpp verify.cpp -o build/verify
build/verify
g++ -std=c++17 -O1 -pthread -fsanitize=thread -Ibuild/include build/src/*.cpp threads.cpp -o build/threads
build/threads
for file in p2p.csv pfls.csv; do cmp "upstream/$file" "src/androidTest/assets/$file"; done

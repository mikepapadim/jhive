#!/usr/bin/env bash
# Optional: installs what TornadoVM needs to put cuFFTDx inside CUDA Tile kernels, under ~/.jhive only.
# The system's CUDA stays as it is. Without this, jHive uses cuFFT. About 1 GB; needs Python 3 and Linux x86-64.
# By running it you accept NVIDIA's licences: https://docs.nvidia.com/cuda/mathdx_tile/license.html
set -euo pipefail
home=$HOME/.jhive
base=https://developer.download.nvidia.com/compute/mathdx-tile/0.5.0/local_installers
archive=mathdx-tile-linux-x86_64-0.5.0.tar.gz
mkdir -p "$home"
python3 -m venv "$home/toolkit"
"$home/toolkit/bin/pip" install -q 'cuda-toolkit[nvcc,nvrtc]==13.5.*' 'nvidia-cuda-tileiras==13.5.*'
nvcc=$(find "$home/toolkit/lib" -path '*/bin/nvcc' -type f | head -1)
printf '#!/bin/sh\nexec "%s" "$@"\n' "$nvcc" > "$home/toolkit/bin/nvcc"
chmod +x "$home/toolkit/bin/nvcc"
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
curl -fL "$base/$archive" -o "$work/$archive"
(cd "$work" && curl -fsSL "$base/md5sum.txt" | grep " $archive\$" | md5sum -c -)
rm -rf "$home/mathdx-tile"; mkdir "$home/mathdx-tile"
tar xzf "$work/$archive" -C "$home/mathdx-tile" --strip-components=1
"$home/toolkit/bin/nvcc" --version | tail -2

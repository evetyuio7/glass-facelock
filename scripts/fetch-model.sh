#!/usr/bin/env bash
set -euo pipefail
dir=app/src/main/assets
mkdir -p "$dir"
curl -fL --retry 3 --connect-timeout 30 "https://huggingface.co/opencv/face_recognition_sface/resolve/main/face_recognition_sface_2021dec_int8.onnx" -o "$dir/sface.onnx.tmp"
echo "2b0e941e6f16cc048c20aee0c8e31f569118f65d702914540f7bfdc14048d78a  $dir/sface.onnx.tmp" | sha256sum -c -
mv "$dir/sface.onnx.tmp" "$dir/sface.onnx"
curl -fL --retry 3 "https://raw.githubusercontent.com/opencv/opencv_zoo/main/models/face_recognition_sface/LICENSE" -o "$dir/SFace-LICENSE.txt"

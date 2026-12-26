#!/usr/bin/env bash
# Turns DemoFootage's output into the images and clip the README and the site use.
#   ./gradlew :desktop:test --tests '*DemoFootage*' --tests '*StageRewindSnapshot.rewind' -Psnapshots && packaging/site-media.sh
# Needs ffmpeg with libx264 and libwebp, and Edge (Windows, Git Bash) for the social preview.
set -euo pipefail
cd "$(dirname "$0")/.."
src=desktop/build/snapshots/demo
img=docs/images
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT

ff() { ffmpeg -v error -y "$@"; }
# The overlay over a game (with a skip), then Stage
ff -framerate 30 -i "$src/overlay/%04d.png" -framerate 30 -i "$src/stage/%04d.png" \
   -filter_complex "[0][1]xfade=transition=fade:duration=0.4:offset=10.6,format=yuv420p" \
   -c:v libx264 -preset slow -crf 20 -movflags +faststart "$img/demo.mp4"
# GitHub plays an animated WebP inline; it does not play a video from the repo
ff -i "$img/demo.mp4" -vf "fps=15,scale=880:-1:flags=lanczos" -c:v libwebp -q:v 62 -compression_level 5 -loop 0 "$img/demo.webp" &
ff -i "$src/overlay/0100.png" -vf scale=1200:-1:flags=lanczos "$img/game-mode.png" &
ff -i "$src/app.png" -vf scale=1600:-1:flags=lanczos -q:v 3 "$img/screenshot.jpg" &
ff -i "$src/stage/0060.png" -q:v 3 "$img/stage.jpg" &
ff -i desktop/build/snapshots/stage-rewind/rewind-wide-dark.png -q:v 3 "$img/rewind.jpg" &
wait
edge="/c/Program Files (x86)/Microsoft/Edge/Application/msedge.exe"
"$edge" --headless=new --disable-gpu --hide-scrollbars --user-data-dir="$(cygpath -w "$tmp/edge")" --window-size=1280,640 \
   --screenshot="$(cygpath -w "$PWD/$img/social-preview.png")" "file:///$(cygpath -m "$PWD/packaging/social-preview.html" | sed 's/ /%20/g')" 2>/dev/null
ls -l "$img"

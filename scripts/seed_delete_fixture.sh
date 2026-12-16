#!/usr/bin/env bash
set -euo pipefail

# Generates a synthetic multi-thousand-file game fixture (Project Zomboid-shaped) directly on the
# connected Android device in 8-way parallel (~500 files/sec over Android FUSE) so deletion speed,
# progress bars, cancellation, and force-stop recovery can be tested repeatedly without downloading
# any game from Steam.
#
# Usage:
#   scripts/seed_delete_fixture.sh [file_count] [dir_name] [depot_id] [manifest_id]
# Examples:
#   just seed-delete-test                    # 5,000 files (~9s) for fast iteration
#   just seed-delete-test 25000              # 25,000 files (~45s) for Project Zomboid-scale stress test

FILE_COUNT="${1:-5000}"
DIR_NAME="${2:-Project_Zomboid}"
DEPOT_ID="${3:-108604}"
MANIFEST_ID="${4:-8750606024603298924}"
WORKERS=8
TARGET_DEVICE_DIR="/sdcard/Download/SteamDepot/games/${DIR_NAME}"

echo "Seeding $TARGET_DEVICE_DIR ($FILE_COUNT files across $WORKERS parallel workers)..."
START_S=$(date +%s)

# 1. Create files in parallel on device (mix of nested .lua and flat .png files like Project Zomboid)
adb shell "
TARGET='$TARGET_DEVICE_DIR'
COUNT='$FILE_COUNT'
WORKERS='$WORKERS'
rm -rf \"\$TARGET\"
mkdir -p \"\$TARGET/.DepotDownloader\"
: > \"\$TARGET/.nomedia\"

PER_WORKER=\$(( (COUNT + WORKERS - 1) / WORKERS ))
w=0
while [ \$w -lt \$WORKERS ]; do
  (
    start=\$(( w * PER_WORKER ))
    end=\$(( start + PER_WORKER ))
    [ \$end -gt \$COUNT ] && end=\$COUNT
    nested_dir=\"\$TARGET/media/lua/pack_\$w\"
    flat_dir=\"\$TARGET/media/textures/sheet_\$w\"
    mkdir -p \"\$nested_dir\" \"\$flat_dir\"
    i=\$start
    while [ \$i -lt \$end ]; do
      if [ \$(( i % 3 )) -eq 0 ]; then
        : > \"\$flat_dir/tile_\${i}.png\"
      else
        bucket=\$(( (i - start) / 100 ))
        sub=\"\$nested_dir/dir_\$bucket\"
        [ -d \"\$sub\" ] || mkdir -p \"\$sub\"
        : > \"\$sub/item_\${i}.lua\"
      fi
      i=\$(( i + 1 ))
    done
  ) &
  w=\$(( w + 1 ))
done
wait
"

# 2. Generate matching .DepotDownloader/resume_<depotId>_v1.json on host and push in 1ms
TMP_CP=$(mktemp)
trap 'rm -f "$TMP_CP"' EXIT
python3 - "$FILE_COUNT" "$WORKERS" "$DEPOT_ID" "$MANIFEST_ID" "$TMP_CP" <<'PY'
import json
import sys

count = int(sys.argv[1])
workers = int(sys.argv[2])
depot_id = int(sys.argv[3])
manifest_id = int(sys.argv[4])
out_path = sys.argv[5]

per_worker = (count + workers - 1) // workers
completed = []
for w in range(workers):
    start = w * per_worker
    end = min(start + per_worker, count)
    for i in range(start, end):
        if i % 3 == 0:
            completed.append(f"media/textures/sheet_{w}/tile_{i}.png")
        else:
            bucket = (i - start) // 100
            completed.append(f"media/lua/pack_{w}/dir_{bucket}/item_{i}.lua")

with open(out_path, "w") as f:
    json.dump(
        {
            "depotId": depot_id,
            "manifestId": manifest_id,
            "completedFiles": completed,
            "partialFileOffsets": {},
        },
        f,
    )
PY

adb push "$TMP_CP" "$TARGET_DEVICE_DIR/.DepotDownloader/resume_${DEPOT_ID}_v1.json" >/dev/null
END_S=$(date +%s)
echo "Done in $((END_S - START_S))s! Open $DIR_NAME in SteamDepot to test deletion."

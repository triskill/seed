#!/bin/sh
# One foreground shell remains alive. It reaps both fixed callers before each handoff.
set -eu
for phase in first gap second; do
    python3 -B - "$phase" < "$HOME/mapping.py"
    node "$HOME/mapping.mjs" "$phase"
    : > "$HOME/$phase.done"
    if [ "$phase" != second ]; then
        while [ ! -f "$HOME/$phase.resume" ]; do sleep 0.1; done
    fi
done
printf '%s\n' MAPPING_OK

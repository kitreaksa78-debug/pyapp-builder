#!/bin/sh
# Host-side checks (Linux, g++ >= 11). They do not need Android or the game.
set -e
cd "$(dirname "$0")"
SRC=../app/src/main/cpp
OUT=${TMPDIR:-/tmp}
FLAGS="-std=c++20 -O2 -Wall -Wextra -Werror -I$SRC"

g++ $FLAGS test_aim_math.cpp $SRC/aim_math.cpp -o "$OUT/test_aim_math"
"$OUT/test_aim_math"

g++ $FLAGS test_process_reader.cpp $SRC/aim_math.cpp $SRC/live_config.cpp $SRC/process_mem.cpp $SRC/game_state.cpp -o "$OUT/test_process_reader"
"$OUT/test_process_reader"

python3 ../tools/check_config.py ../app/src/main/assets/game.json

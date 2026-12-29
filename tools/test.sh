#!/usr/bin/env bash
# test.sh APP: Blood tests, then core/samples.txt through the 64-bit and the 32-bit core, which must answer the same.
# Each line of samples.txt is `OP|input`; an input `hex:...` is a binary request (see host.c).
# APP/test/*.java, if any, are tests of plain Java logic (no Android): each class with a main is run on the PC.
set -euo pipefail
. "$(dirname "$0")/env.sh"; A=$1; T=$(mktemp -d); trap 'rm -rf "$T"' EXIT; J=$ROOT/common/jni
# The same optimization as the released core.
CORE_OPT=3; . "$ROOT/$A/app.conf"
# Independent steps run at the same time.
(cd "$ROOT/$A/core" && nice "$BLOOD" test) > "$T/test.log" 2>&1 & P1=$!
( (cd "$ROOT/$A/core" && nice "$BLOOD" build "$A" --emit cdylib --opt "$CORE_OPT" --emit-header "$T/blood_core.h" -o "$T/libcore.so")
  "$HOSTCC" -O1 -Wall -Werror -I"$T" -I"$J" "$J/host.c" "$J/core_direct.c" -L"$T" -lcore -Wl,-rpath,"$T" -o "$T/direct"
) > "$T/direct.log" 2>&1 & P2=$!
( core_wasm "$A" "$T"
  "$HOSTCC" -O1 $WASM_FLAGS -I"$T" -I"$J" "$J/host.c" "$J/core_wasm.c" "$T/blood_core_wasm.c" $WASM_SOURCES -lm -lpthread -o "$T/wasm"
) > "$T/wasm.log" 2>&1 & P3=$!
bad=0
wait $P1 || bad=1; wait $P2 || bad=1; wait $P3 || bad=1
grep -hvE "^(query-v2|ok: built)" "$T"/*.log || true
[ $bad = 0 ] || exit 1
for op in $(cut -d'|' -f1 "$ROOT/$A/core/samples.txt" | sort -un); do
  grep "^$op|" "$ROOT/$A/core/samples.txt" | cut -d'|' -f2- > "$T/in"
  "$T/direct" "$op" < "$T/in" > "$T/a"; "$T/wasm" "$op" < "$T/in" > "$T/b"
  diff "$T/a" "$T/b" || { echo "$A: 64 and 32-bit differ (op $op)"; exit 1; }
  if [ "${SHOW:-}" ]; then cat "$T/a"; fi
done
if [ -d "$ROOT/$A/test" ]; then
  "$JDK/bin/javac" -nowarn -d "$T/java" -sourcepath "$ROOT/$A/java:$ROOT/common/java" "$ROOT/$A"/test/*.java
  # A test in a package can reach the classes it tests.
  for f in "$ROOT/$A"/test/*.java; do "$JDK/bin/java" -ea -cp "$T/java" "$(sed -n 's/^package \(.*\);/\1./p' "$f")$(basename "$f" .java)"; done
fi
echo "$A: ok, $(wc -l < "$ROOT/$A/core/samples.txt") samples match in 64 and 32 bits"

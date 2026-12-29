#!/usr/bin/env bash
# fakeapps.sh [N]: builds out/fakeapps.apk, one package with N launcher entries (none opens), to try long lists on an
# emulator. Uninstall with: adb uninstall test.fakeapps
set -euo pipefail
. "$(dirname "$0")/../../tools/env.sh"; N=${1:-48}; T=$(mktemp -d); trap 'rm -rf "$T"' EXIT; O=$ROOT/out; mkdir -p "$O" "$T/res/drawable"
python3 - "$T" "$N" <<'PY'
import sys, colorsys
t, n = sys.argv[1], int(sys.argv[2])
names = ("Agenda Banco Brújula Cámara Clima Contactos Correo Diario Dinero Documentos Energía Equipo Fotos Garage "
         "Gimnasio Hogar Idiomas Juegos Kiosco Lector Libros Mapas Mensajes Mercado Música Noticias Ñandú Ofertas "
         "Pagos Películas Planes Podcast Radio Recetas Reloj Salud Seguros Tareas Teatro Tienda Transporte Tránsito "
         "Viajes Videos Vuelos Wallet YouTube Zoom").split()
acts = []
for i in range(n):
    r, g, b = colorsys.hsv_to_rgb((i * 0.137) % 1, 0.6, 0.85)
    c = "#%02X%02X%02X" % (int(r * 255), int(g * 255), int(b * 255))
    d = "".join("M%d,%dh%dv%dh-%dz" % (8 + (k * 13 + i) % 30, 8 + (k * 7 + i * 3) % 30, 6 + k, 6 + k, 6 + k) for k in range(3))
    open("%s/res/drawable/i%d.xml" % (t, i), "w").write(
        '<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="48dp" android:height="48dp" '
        'android:viewportWidth="48" android:viewportHeight="48"><path android:fillColor="%s" android:pathData="M24,2a22,22 0 1,0 0.1,0z"/>'
        '<path android:fillColor="#FFFFFF" android:pathData="%s"/></vector>' % (c, d))
    label = names[i % len(names)] + (" %d" % (i // len(names) + 1) if i >= len(names) else "")
    acts.append('<activity android:name=".A%d" android:exported="true" android:label="%s" android:icon="@drawable/i%d"><intent-filter>'
                '<action android:name="android.intent.action.MAIN"/><category android:name="android.intent.category.LAUNCHER"/>'
                '</intent-filter></activity>' % (i, label, i))
open(t + "/AndroidManifest.xml", "w").write('<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="test.fakeapps">'
    '<application android:hasCode="false" android:label="Fake apps">%s</application></manifest>' % "".join(acts))
PY
KEY=$T/key.jks; "$JDK/bin/keytool" -genkeypair -keystore "$KEY" -storepass debugdebug -alias t -keyalg EC -groupname secp256r1 -validity 100 -dname CN=test 2>/dev/null
"$TOOLS/aapt2" compile --dir "$T/res" -o "$T/res.zip"
"$TOOLS/aapt2" link -I "$PLATFORM" --manifest "$T/AndroidManifest.xml" --min-sdk-version 29 --target-sdk-version 36 -o "$T/a.apk" "$T/res.zip"
"$TOOLS/zipalign" -f 4 "$T/a.apk" "$T/b.apk"
"$TOOLS/apksigner" sign --ks "$KEY" --ks-pass pass:debugdebug --out "$O/fakeapps.apk" "$T/b.apk"
echo "$O/fakeapps.apk ($N entries)"

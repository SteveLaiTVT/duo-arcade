set -euo pipefail

project="$(cd "$(dirname "$0")/.." && pwd)"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [[ -z "$sdk" ]]; then
  printf '%s\n' '请设置 ANDROID_HOME，并安装 Android 35 平台与 36.0.0 Build Tools。' >&2
  exit 1
fi
tools="${ANDROID_BUILD_TOOLS:-$sdk/build-tools/36.0.0}"
platform="$sdk/platforms/android-35/android.jar"
if [[ ! -f "$platform" || ! -x "$tools/aapt2" ]]; then
  printf '%s\n' '未找到 Android 35 平台或 36.0.0 Build Tools。' >&2
  exit 1
fi

out="${1:-$project/dist/duo-arcade.apk}"
version="$(node -p "require(process.argv[1]).version" "$project/package.json")"
IFS=. read -r major minor patch <<< "$version"
version_code=$((major * 10000 + minor * 100 + patch))
temp="$(mktemp -d)"
trap 'rm -rf "$temp"' EXIT
mkdir -p "$temp/classes" "$temp/dex" "$(dirname "$out")"
dependency_cache="${XDG_CACHE_HOME:-$HOME/.cache}/duo-arcade/android"
mkdir -p "$dependency_cache"

android_dependency() {
  local path="$1" checksum="$2" target="$dependency_cache/${1##*/}"
  if [[ ! -f "$target" ]] || ! printf '%s  %s\n' "$checksum" "$target" | shasum -a 256 -c -s; then
    local downloaded="$temp/${1##*/}"
    if ! curl -fsSL --retry 2 --max-time 30 "https://maven-central.storage-download.googleapis.com/maven2/$path" -o "$downloaded"; then
      curl -fsSL --retry 2 --max-time 30 "https://repo.maven.apache.org/maven2/$path" -o "$downloaded" || return 1
    fi
    printf '%s  %s\n' "$checksum" "$downloaded" | shasum -a 256 -c -s || return 1
    mv "$downloaded" "$target"
  fi
  printf '%s\n' "$target"
}

okhttp=$(android_dependency com/squareup/okhttp3/okhttp-android/5.3.2/okhttp-android-5.3.2.aar \
  f1a78812ebeef4d45eee0dbeb4f27347210f564d2b8ee411f012ce8573b0a658)
okio=$(android_dependency com/squareup/okio/okio-jvm/3.16.4/okio-jvm-3.16.4.jar \
  2196b993cd34dbbd919e7e01f57a4781b58bee80f86106163e287c20343a96a7)
kotlin=$(android_dependency org/jetbrains/kotlin/kotlin-stdlib/2.2.21/kotlin-stdlib-2.2.21.jar \
  6558a3d233da56a20934b32159f9db5f86ed5816ef098f78a2c223dc6abb79dd)
unzip -p "$okhttp" classes.jar > "$temp/okhttp.jar"

mkdir -p "$temp/assets/bead-workshop"
cp "$project/android/assets/bead-workshop/"* "$temp/assets/bead-workshop/"
for file in games.js bead-art.js; do
  cp "$project/public/$file" "$temp/assets/bead-workshop/"
done
cp "${ARCADE_APP_BEAD_STARTER:-$project/public/bead-starter.json}" "$temp/assets/bead-starter.json"
if [[ -n "${ARCADE_APP_ROOM_PASSWORD:-}" ]]; then
  node -e 'require("node:fs").writeFileSync(process.argv[1], JSON.stringify({
    version: process.argv[2], password: process.env.ARCADE_APP_ROOM_PASSWORD.trim()
  }))' "$temp/assets/production-room.json" "$version_code"
fi

"$tools/aapt2" compile --dir "$project/android/res" -o "$temp/res.zip"
"$tools/aapt2" link -I "$platform" --manifest "$project/android/AndroidManifest.xml" \
  --version-code "$version_code" --version-name "$version" -R "$temp/res.zip" -A "$temp/assets" -o "$temp/raw.apk"
java -m jdk.compiler/com.sun.tools.javac.Main -source 11 -target 11 -Xlint:-options -encoding UTF-8 -classpath "$platform:$temp/okhttp.jar:$okio:$kotlin" -d "$temp/classes" \
  "$project"/android/src/games/duoarcade/*.java
java -m jdk.jartool/sun.tools.jar.Main --create --file "$temp/classes.jar" -C "$temp/classes" .
"$tools/d8" --release --min-api 26 --lib "$platform" --output "$temp/dex" \
  "$temp/classes.jar" "$temp/okhttp.jar" "$okio" "$kotlin"
java -m jdk.jartool/sun.tools.jar.Main uf "$temp/raw.apk" -C "$temp/dex" .
"$tools/zipalign" -p -f 4 "$temp/raw.apk" "$temp/aligned.apk"

keystore="${ARCADE_KEYSTORE:-}"
if [[ -z "$keystore" ]]; then
  keystore="${XDG_DATA_HOME:-$HOME/.local/share}/duo-arcade/preview.keystore"
  mkdir -p "$(dirname "$keystore")"
  export ARCADE_STORE_PASS='android'
  export ARCADE_KEY_PASS='android'
  ARCADE_KEY_ALIAS='duo-arcade-preview'
  if [[ ! -f "$keystore" ]]; then
    keytool -genkeypair -keystore "$keystore" -storepass:env ARCADE_STORE_PASS -keypass:env ARCADE_KEY_PASS \
      -alias "$ARCADE_KEY_ALIAS" -dname 'CN=Duo Arcade Preview' -keyalg RSA -keysize 2048 -validity 10000
  fi
fi
: "${ARCADE_KEY_ALIAS:?请设置签名别名}" "${ARCADE_STORE_PASS:?请设置签名库密码}" "${ARCADE_KEY_PASS:?请设置签名密钥密码}"
"$tools/apksigner" sign --ks "$keystore" --ks-key-alias "$ARCADE_KEY_ALIAS" \
  --ks-pass env:ARCADE_STORE_PASS --key-pass env:ARCADE_KEY_PASS --out "$out" "$temp/aligned.apk"
"$tools/apksigner" verify "$out"
printf '%s\n' "$out"

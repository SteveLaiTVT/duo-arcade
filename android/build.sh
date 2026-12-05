set -euo pipefail

project="$(cd "$(dirname "$0")/.." && pwd)"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [[ -z "$sdk" ]]; then
  printf '%s\n' '请设置 ANDROID_HOME，并安装 Android 35 平台与 35.0.0 Build Tools。' >&2
  exit 1
fi
tools="${ANDROID_BUILD_TOOLS:-$sdk/build-tools/35.0.0}"
if [[ ! -x "$tools/aapt2" && -x "$sdk/build-tools/android-15/aapt2" ]]; then
  tools="$sdk/build-tools/android-15"
fi
platform="$sdk/platforms/android-35/android.jar"
if [[ ! -f "$platform" || ! -x "$tools/aapt2" ]]; then
  printf '%s\n' '未找到 Android 35 平台或 Build Tools。' >&2
  exit 1
fi

out="${1:-$project/dist/duo-arcade.apk}"
version="$(node -p "require(process.argv[1]).version" "$project/package.json")"
IFS=. read -r major minor patch <<< "$version"
version_code=$((major * 10000 + minor * 100 + patch))
temp="$(mktemp -d)"
trap 'rm -rf "$temp"' EXIT
mkdir -p "$temp/classes" "$temp/dex" "$(dirname "$out")"
mkdir -p "$temp/assets/bead-workshop"
cp "$project/android/assets/bead-workshop/"* "$temp/assets/bead-workshop/"
for file in style.css icons.js games.js bead-studio.css bead-studio.js bead-art.js bead-crop.js bead-frame.js bead-gif.js; do
  cp "$project/public/$file" "$temp/assets/bead-workshop/"
done

"$tools/aapt2" compile --dir "$project/android/res" -o "$temp/res.zip"
"$tools/aapt2" link -I "$platform" --manifest "$project/android/AndroidManifest.xml" \
  --version-code "$version_code" --version-name "$version" -R "$temp/res.zip" -A "$temp/assets" -o "$temp/raw.apk"
java -m jdk.compiler/com.sun.tools.javac.Main -source 11 -target 11 -Xlint:-options -encoding UTF-8 -classpath "$platform" -d "$temp/classes" \
  "$project"/android/src/games/duoarcade/*.java
java -m jdk.jartool/sun.tools.jar.Main --create --file "$temp/classes.jar" -C "$temp/classes" .
"$tools/d8" --release --min-api 26 --lib "$platform" --output "$temp/dex" "$temp/classes.jar"
java -m jdk.jartool/sun.tools.jar.Main uf "$temp/raw.apk" -C "$temp/dex" classes.dex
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

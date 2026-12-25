#!/usr/bin/env bash
# SPDX-License-Identifier: LicenseRef-MITNC-1.1
# Rights-Reserved: TDM reserved under EU 2019/790 Art. 4(3), subject to LICENSE
#
# SwitchToiOS 零 Gradle 命令行构建脚本。
#
# 可通过环境变量覆盖默认路径与签名配置：
#   ANDROID_JAR    Android 平台 android.jar 路径（默认自动探测系统或 $ANDROID_HOME）
#   DX_JAR         dx.jar 路径（仅在系统无 d8 / dalvik-exchange 时回退使用）
#   KEYSTORE       签名密钥库路径（默认 ./switchtoios.jks，不存在时自动生成本地测试密钥）
#   KEY_ALIAS      密钥别名（默认 switchtoios）
#   KEYSTORE_PASS  密钥库密码（默认 switchtoios）
#   KEY_PASS       私钥密码（默认同 KEYSTORE_PASS）
#   OUT_APK        输出 APK 路径（默认 ./SwitchToiOS.apk）
set -euo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
BUILD="$HERE/build"
KEYSTORE="${KEYSTORE:-$HERE/switchtoios.jks}"
KEY_ALIAS="${KEY_ALIAS:-switchtoios}"
KEYSTORE_PASS="${KEYSTORE_PASS:-switchtoios}"
KEY_PASS="${KEY_PASS:-$KEYSTORE_PASS}"
OUT_APK="${OUT_APK:-$HERE/SwitchToiOS.apk}"
DX_JAR="${DX_JAR:-$HERE/tools/dx.jar}"

# 自动定位 android.jar：优先使用外部传入的 ANDROID_JAR，其次探测常见安装路径
if [ -z "${ANDROID_JAR:-}" ]; then
    for candidate in \
        /usr/lib/android-sdk/platforms/android-23/android.jar \
        /usr/lib/android-sdk/platforms/android-*/android.jar \
        "${ANDROID_HOME:-/nonexistent}"/platforms/android-*/android.jar \
        "${ANDROID_SDK_ROOT:-/nonexistent}"/platforms/android-*/android.jar; do
        if [ -f "$candidate" ]; then
            ANDROID_JAR="$candidate"
            break
        fi
    done
fi

if [ -z "${ANDROID_JAR:-}" ] || [ ! -f "$ANDROID_JAR" ]; then
    echo "error: android.jar not found; install android-sdk-platform-23 or set ANDROID_JAR" >&2
    exit 1
fi

rm -rf "$BUILD"
mkdir -p "$BUILD/gen" "$BUILD/obj" "$BUILD/apk"

# 1. 解析资源并生成 R.java
aapt package -f -m \
    -J "$BUILD/gen" \
    -M "$HERE/AndroidManifest.xml" \
    -S "$HERE/res" \
    -I "$ANDROID_JAR"

# 2. 编译 Java 源码（输出 Java 8 字节码以兼容 dx / d8）
javac --release 8 \
    -classpath "$ANDROID_JAR" \
    -d "$BUILD/obj" \
    "$BUILD/gen/com/venus/switchtoios/R.java" \
    "$HERE/src/com/venus/switchtoios/MainActivity.java"

# 3. 将 .class 打包转换为 classes.dex（按 d8 -> dalvik-exchange -> dx.jar 优先级回退）
if command -v d8 >/dev/null 2>&1; then
    CLASS_FILES=()
    while IFS= read -r -d '' f; do
        CLASS_FILES+=("$f")
    done < <(find "$BUILD/obj" -name '*.class' -print0)
    d8 --min-api 23 --lib "$ANDROID_JAR" --output "$BUILD/apk" "${CLASS_FILES[@]}"
elif command -v dalvik-exchange >/dev/null 2>&1; then
    dalvik-exchange --dex --output="$BUILD/apk/classes.dex" "$BUILD/obj"
elif [ -f "$DX_JAR" ]; then
    java -jar "$DX_JAR" --dex --output="$BUILD/apk/classes.dex" "$BUILD/obj"
else
    echo "error: need d8, dalvik-exchange, or DX_JAR ($DX_JAR) to generate classes.dex" >&2
    exit 1
fi

# 4. 打包未签名 APK（包含资源表、清单与 classes.dex）
aapt package -f \
    -M "$HERE/AndroidManifest.xml" \
    -S "$HERE/res" \
    -I "$ANDROID_JAR" \
    -F "$BUILD/unsigned.apk" \
    "$BUILD/apk"

# 5. 对齐 APK（4 字节对齐，降低安装与运行期内存占用）
if command -v zipalign >/dev/null 2>&1; then
    zipalign -f -p 4 "$BUILD/unsigned.apk" "$BUILD/aligned.apk"
    SIGN_IN="$BUILD/aligned.apk"
else
    SIGN_IN="$BUILD/unsigned.apk"
fi

# 6. 若未提供外部密钥库，则在本地一次性生成自签名密钥（已加入 .gitignore，切勿提交）
if [ ! -f "$KEYSTORE" ]; then
    keytool -genkeypair -v \
        -keystore "$KEYSTORE" \
        -alias "$KEY_ALIAS" \
        -keyalg RSA -keysize 2048 -validity 36500 \
        -storepass "$KEYSTORE_PASS" -keypass "$KEY_PASS" \
        -dname "CN=SwitchToiOS, OU=Venus, O=HackiOS, L=CN, ST=CN, C=CN"
fi

# 7. 使用 APK Signature Scheme v1/v2/v3 签名并校验
apksigner sign \
    --ks "$KEYSTORE" \
    --ks-key-alias "$KEY_ALIAS" \
    --ks-pass "pass:$KEYSTORE_PASS" \
    --key-pass "pass:$KEY_PASS" \
    --out "$OUT_APK" \
    "$SIGN_IN"

apksigner verify --verbose "$OUT_APK" | grep -E "Verifies|Verified using"
ls -lh "$OUT_APK"

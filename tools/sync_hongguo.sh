#!/usr/bin/env bash
# 红果协议层同步 + 发布一条龙：上游修复 → 本机一键跟进
#
# 用法（Git Bash 里执行）：
#   bash tools/sync_hongguo.sh "更新说明一句话"
#
# 做的事：
#   1. 从上游 hongguoTV 拉最新协议代码（走 jsdelivr 镜像，raw.githubusercontent 本机不通）
#   2. 替换 app 里的 com.hongguotv.core 包
#   3. 自动递增 versionCode，构建 release 包
#   4. 更新 version.json
#   5. 若根目录有 gitee_token.txt（私人令牌，gitignore 已排除），自动创建 gitee 发行版并上传 APK
#   6. 打印剩余手动步骤（git push）
set -e
cd "$(dirname "$0")/.."

NOTES="${1:-跟进上游红果协议修复}"
UPSTREAM="tsukiyo-zero/hongguoTV@main"
SYNC_DIR=".tmp_probe/sync"
CORE_DST="app/src/main/java/com/hongguotv/core"

echo "== 1/6 拉取上游文件清单 =="
mkdir -p "$SYNC_DIR/core"
curl -s --max-time 60 "https://api.github.com/repos/tsukiyo-zero/hongguoTV/git/trees/main?recursive=1" -o "$SYNC_DIR/tree.json"
python -c "
import json
d = json.load(open('$SYNC_DIR/tree.json', encoding='utf-8'))
paths = [t['path'] for t in d['tree'] if t['path'].startswith('kotlin-tv/core/src/main/kotlin/') and t['path'].endswith('.kt')]
open('$SYNC_DIR/core_files.txt','w',newline='\n').write('\n'.join(paths))
print(len(paths), 'files')
"

echo "== 2/6 下载并替换协议层 =="
while IFS= read -r p; do
  [ -z "$p" ] && continue
  f="$SYNC_DIR/core/$(basename "$p")"
  curl -s --max-time 60 "https://fastly.jsdelivr.net/gh/$UPSTREAM/$p" -o "$f"
  grep -q "package com.hongguotv.core" "$f" || { echo "下载异常: $p"; exit 1; }
done < "$SYNC_DIR/core_files.txt"
rm -rf "$CORE_DST" && mkdir -p "$CORE_DST"
cp "$SYNC_DIR/core/"*.kt "$CORE_DST/"
rm -f "$CORE_DST/Probe.kt"
echo "已更新 $(ls "$CORE_DST" | wc -l) 个文件"

echo "== 3/6 递增版本号 =="
python - <<'EOF'
import re
p = 'app/build.gradle'
s = open(p, encoding='utf-8').read()
code = int(re.search(r'versionCode (\d+)', s).group(1))
minor = re.search(r'versionName "1\.(\d+)"', s).group(1)
s = s.replace(f'versionCode {code}', f'versionCode {code+1}')
s = s.replace(f'versionName "1.{minor}"', f'versionName "1.{int(minor)+1}"')
open(p, 'w', encoding='utf-8', newline='\n').write(s)
print(f'versionCode {code+1}, versionName 1.{int(minor)+1}')
EOF

echo "== 4/6 构建 release =="
./gradlew.bat :app:assembleRelease -q
APK="app/build/outputs/apk/release/app-release.apk"
[ -f "$APK" ] || { echo "构建失败"; exit 1; }

VER_CODE=$(grep -oP 'versionCode \K\d+' app/build.gradle)
VER_NAME=$(grep -oP 'versionName "\K[^"]+' app/build.gradle)
TAG="v$VER_NAME"
SIZE=$(stat -c%s "$APK")

echo "== 5/6 更新 version.json =="
cat > version.json <<EOF
{
  "versionCode": $VER_CODE,
  "versionName": "$VER_NAME",
  "notes": "$NOTES",
  "url": "https://gitee.com/hutuxian/bigPing/releases/download/$TAG/app-release.apk",
  "size": $SIZE
}
EOF
cat version.json

echo "== 6/6 发布到 gitee =="
if [ -f gitee_token.txt ]; then
  TOKEN=$(tr -d ' \r\n' < gitee_token.txt)
  # 中文说明走 UTF-8 文件传参（Windows 控制台直接传中文会编码错乱）
  BODY_FILE=$(mktemp)
  printf '%s' "$NOTES" > "$BODY_FILE"
  # 同名发行版已存在则复用，否则新建
  REL_ID=$(curl -s --max-time 30 "https://gitee.com/api/v5/repos/hutuxian/bigPing/releases/tags/$TAG" | python -c "import json,sys; print(json.load(sys.stdin).get('id',''))" 2>/dev/null || true)
  if [ -z "$REL_ID" ]; then
    REL_ID=$(curl -s --max-time 30 -X POST "https://gitee.com/api/v5/repos/hutuxian/bigPing/releases" \
      --form-string access_token="$TOKEN" --form-string tag_name="$TAG" --form-string name="$TAG" \
      -F "body=<$BODY_FILE" --form-string target_commitish=master \
      | python -c "import json,sys; print(json.load(sys.stdin).get('id',''))")
  fi
  rm -f "$BODY_FILE"
  [ -n "$REL_ID" ] || { echo "创建发行版失败，请检查 token"; exit 1; }
  curl -s --max-time 300 -X POST "https://gitee.com/api/v5/repos/hutuxian/bigPing/releases/$REL_ID/attach_files" \
    --form-string access_token="$TOKEN" -F "file=@$APK" > /dev/null
  echo "已上传 APK 到发行版 $TAG"
else
  echo "（无 gitee_token.txt，跳过自动发布）"
fi

echo ""
echo "===== 剩余手动步骤 ====="
echo "1. git add -A && git commit -m \"$NOTES\" && git push"
[ -f gitee_token.txt ] || echo "2. 到 gitee 网页创建发行版 $TAG 并上传 $APK"
echo "3. 电视下次打开 App 会提示升级（或 设置 → 检查更新）"

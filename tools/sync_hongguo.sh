#!/usr/bin/env bash
# 红果协议层同步 + 发布一条龙：上游修复 → 本机一键跟进
#
# 用法（Git Bash 里执行）：
#   bash tools/sync_hongguo.sh "更新说明一句话"
#
# 做的事：
#   1. 从上游 hongguoTV 拉最新协议代码（走 jsdelivr 镜像，raw.githubusercontent 本机不通）
#   2. 与本地逐个文件对比，无变动直接退出（不发版）
#   3. 有变动才替换 app 里的 com.hongguotv.core 包
#   4. 自动递增 versionCode，构建 release 包
#   5. 更新 version.json
#   6. 若根目录有 gitee_token.txt（私人令牌，gitignore 已排除），自动创建 gitee 发行版并上传 APK
#   7. 打印剩余手动步骤（git push）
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

echo "== 2/6 下载上游并对比本地 =="
while IFS= read -r p; do
  [ -z "$p" ] && continue
  f="$SYNC_DIR/core/$(basename "$p")"
  curl -s --max-time 60 "https://fastly.jsdelivr.net/gh/$UPSTREAM/$p" -o "$f"
  grep -q "package com.hongguotv.core" "$f" || { echo "下载异常: $p"; exit 1; }
done < "$SYNC_DIR/core_files.txt"

# 与本地协议层逐个文件对比：无变动则不发版（探测脚本 Probe.kt 不入库，排除对比）
CHANGED=0
for f in "$SYNC_DIR/core/"*.kt; do
  b=$(basename "$f")
  [ "$b" = "Probe.kt" ] && continue
  if ! cmp -s "$f" "$CORE_DST/$b"; then
    echo "变动: $b"
    CHANGED=1
  fi
done
# 本地有而上游已删除的文件也算变动
for f in "$CORE_DST/"*.kt; do
  b=$(basename "$f")
  [ -f "$SYNC_DIR/core/$b" ] || { echo "上游已删除: $b"; CHANGED=1; }
done
if [ "$CHANGED" = "0" ]; then
  echo "协议层与上游一致，无变动，不发版。"
  exit 0
fi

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

# git-bash 的 grep -P 在当前 locale 下不可用，用 sed 提取版本号
VER_CODE=$(sed -n 's/.*versionCode \([0-9][0-9]*\).*/\1/p' app/build.gradle | head -1)
VER_NAME=$(sed -n 's/.*versionName "\([^"]*\)".*/\1/p' app/build.gradle | head -1)
TAG="v$VER_NAME"
SIZE=$(stat -c%s "$APK")
[ -n "$VER_CODE" ] && [ -n "$VER_NAME" ] || { echo "版本号提取失败"; exit 1; }

echo "== 5/6 更新 version.json =="
# 用 python 写 JSON，避免更新说明里的引号/中文破坏格式
VERSION_CODE=$VER_CODE VERSION_NAME=$VER_NAME VERSION_TAG=$TAG APK_SIZE=$SIZE NOTES="$NOTES" python - <<'EOF'
import json, os
json.dump({
    "versionCode": int(os.environ["VERSION_CODE"]),
    "versionName": os.environ["VERSION_NAME"],
    "notes": os.environ["NOTES"],
    "url": "https://gitee.com/hutuxian/bigPing/releases/download/%s/app-release.apk" % os.environ["VERSION_TAG"],
    "size": int(os.environ["APK_SIZE"]),
}, open("version.json", "w", encoding="utf-8"), ensure_ascii=False, indent=2)
open("version.json", "a", encoding="utf-8", newline="\n").write("\n")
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

#!/bin/bash
# db/gen/run.sh —— 按顺序「重导编号基线 → 生成 SQL → 导入」，逐个症状跑
# 用法：bash db/gen/run.sh sleep_dream sleep_wake sleep_early
# 每轮都重新导 zd 表，保证新指征编号不撞号（发号只能顺序来）
set -u
ROOT=/d/dev/ai-inquiry
MYSQL=/d/mysql/install/bin/mysql.exe
DB="--default-character-set=utf8mb4 -uai_inquiry -pai_inquiry_2026 ai_inquiry"

cd "$ROOT" || exit 1
for k in "$@"; do
  echo "=== $k ==="
  $MYSQL $DB -N -e "SELECT code, content, content_normalized, collectability, evidence_level, IFNULL(source_text,'NULL') FROM zd ORDER BY sort,id;" 2>/dev/null | grep -av Warning > db/gen/zd_dump.tsv
  node -e "
    const fs=require('fs');
    const rows=fs.readFileSync('db/gen/zd_dump.tsv','utf8').trim().split(/\r?\n/).map(l=>l.split('\t'));
    const zds=rows.map(r=>({code:r[0],content:r[1],n:r[2],collect:r[3],ev:r[4],src:r[5]==='NULL'?null:r[5]}));
    const maxSeq=Math.max(...zds.map(z=>parseInt(z.code.slice(3),10)));
    fs.writeFileSync('db/gen/existing.json',JSON.stringify({maxSeq,zds},null,1));
  "
  node db/gen/g.mjs "$k" || { echo "  ✗ 生成失败，停止"; exit 1; }
  OUT=$($MYSQL $DB < "db/$k.sql" 2>&1 | grep -av Warning)
  if echo "$OUT" | grep -q "ERROR"; then
    echo "  ✗ 导入报错，停止："
    echo "$OUT" | head -5
    exit 1
  fi
  echo "  → 已导入"
done
echo "全部完成"

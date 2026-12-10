# -*- coding: utf-8 -*-
"""生成 body_part_base：部位锚点 -> 关联病（从教材正文统计）"""
import json, os, urllib.request, urllib.parse, collections, sys

HOST = "http://36.133.244.183:18080"
TOK = sys.argv[1]
MIN_HITS = 2   # 一个病正文里只提过一次的，算偶然提及，不收
CACHE = "D:/tmp/kb_chunks_cache.json"


def api(path, **params):
    q = urllib.parse.urlencode({"size": 200, **params})
    req = urllib.request.Request(f"{HOST}{path}?{q}",
                                 headers={"Authorization": f"Bearer {TOK}"})
    return json.load(urllib.request.urlopen(req, timeout=120))


if os.path.exists(CACHE):
    cache = json.load(open(CACHE, encoding="utf-8"))
    chunks, BASE_NAME = cache["chunks"], cache["bases"]
    print("用本地缓存：切片 %d / 库 %d" % (len(chunks), len(BASE_NAME)))
else:
    chunks, page = [], 1
    while True:
        d = api("/api/kb/chunks", page=page)
        r = d.get("data") or {}
        recs = r.get("records") or []
        if not recs:
            break
        chunks.extend(recs)
        if len(chunks) >= (r.get("total") or 0):
            break
        page += 1
    _base = (api("/api/kb/bases").get("data") or {})
    _brows = _base.get("records") if isinstance(_base, dict) else _base
    BASE_NAME = {b["id"]: (b.get("name") or "").strip() for b in (_brows or [])}
    json.dump({"chunks": chunks, "bases": BASE_NAME},
              open(CACHE, "w", encoding="utf-8"), ensure_ascii=False)
    print("已缓存：切片 %d / 库 %d" % (len(chunks), len(BASE_NAME)))

# 只统计教材正文：排除部位词表自己
CHUNKS = [c for c in chunks if c.get("baseId")]

# 锚点 -> 教材里实际出现的写法（不是患者口语，口语在 kb_chunk 那份别名里）
TEXTBOOK = {
    "头":   ["头部", "头痛", "头胀", "头重", "头晕", "头昏", "头脑"],
    "前额": ["前额", "额部", "眉棱"],
    "巅顶": ["巅顶", "头顶"],
    "后枕": ["后枕", "枕部", "后脑"],
    "面":   ["面部", "面颊"],
    "目":   ["目赤", "目眩", "两目", "双目", "眼目"],
    "鼻":   ["鼻塞", "鼻窍", "鼻部", "鼻中"],
    "耳":   ["耳聋", "耳鸣", "耳部", "两耳"],
    "口腔": ["口腔", "口舌", "口疮"],
    "牙":   ["牙齿", "牙痛", "牙龈", "齿龈"],
    "咽":   ["咽喉", "咽部", "咽痛", "喉中", "喉核"],
    "颈项": ["颈项", "颈部", "脖颈"],
    "肩":   ["肩部", "肩背", "肩关节"],
    "背":   ["背部", "背痛", "腰背"],
    "胸":   ["胸部", "胸中", "胸膺", "胸闷", "胸痛", "胸胁"],
    "胁":   ["胁肋", "胁下", "两胁", "胁痛"],
    "脘":   ["胃脘", "脘腹", "脘部", "心下"],
    "大腹": ["大腹", "腹部", "腹中"],
    "小腹": ["小腹", "少腹"],
    "脐周": ["脐周", "脐腹", "绕脐"],
    "腰":   ["腰部", "腰痛", "腰膝", "腰酸", "腰脊"],
    "上肢": ["上肢", "手臂", "两臂"],
    "手":   ["手指", "手掌", "手足", "两手"],
    "指":   ["手指", "指端", "指节"],
    "下肢": ["下肢", "双下肢", "两腿", "腿部"],
    "膝":   ["膝部", "膝关", "腰膝", "膝盖"],
    "足":   ["足部", "足趾", "足心", "足跟", "双足", "两足", "手足"],
    "足跟": ["足跟", "脚跟"],
    "足底": ["足底", "脚底", "足心"],
    "足趾": ["足趾", "脚趾"],
    "踝":   ["踝部", "足踝", "踝关"],
    "皮肤": ["皮肤", "肌肤", "肌表"],
    "乳":   ["乳房", "乳癖", "乳汁"],
    "全身": ["全身", "周身", "遍身"],
}

by_base = collections.defaultdict(list)
names = {}
for c in CHUNKS:
    b = c.get("baseId")
    by_base[b].append(c.get("content") or "")
    names.setdefault(b, BASE_NAME.get(b, "库" + str(b)))

rows = []
print("%-8s %4s  %s" % ("锚点", "关联病", "明细"))
print("-" * 100)
for a, words in TEXTBOOK.items():
    hit = {}
    for b, texts in by_base.items():
        n = sum(t.count(w) for t in texts for w in words)
        if n >= MIN_HITS:
            hit[b] = n
    for b, n in hit.items():
        rows.append((a, b, n))
    top = "、".join("%s(%d)" % (names[b], n)
                    for b, n in sorted(hit.items(), key=lambda x: -x[1])[:6])
    print("%-8s %4d  %s" % (a, len(hit), top))

print("\n共 %d 条边（部位×病），阈值 hits>=%d" % (len(rows), MIN_HITS))

sql = ["-- 部位锚点 -> 关联病（2026-11-25）",
       "--",
       "-- 用途：患者说「脚」认出锚点「足」后，把检索范围限定到「教材里讲过足」的病，",
       "--       再走召回+重排。不收窄的话，「我脚不舒服」会召回不寐、胃痞、心悸这类",
       "--       只因为「不舒」两个字命中的噪声。",
       "--",
       "-- 生成：db/gen/body_part_base.py，扫全库 %d 片教材正文（不含部位词表本身），" % len(CHUNKS),
       "--       hits = 该病正文里部位写法出现的次数，< %d 次的算偶然提及不收。" % MIN_HITS,
       "-- 重跑：改了教材要重新生成；改词表不用动这张表。",
       "",
       "CREATE TABLE IF NOT EXISTS `body_part_base` (",
       "  `id`        int      NOT NULL AUTO_INCREMENT,",
       "  `part_name` varchar(32) NOT NULL COMMENT '部位锚点名，对应 kb_chunk.title',",
       "  `base_id`   bigint   NOT NULL COMMENT '知识库 id（一个病一个库）',",
       "  `hits`      int      NOT NULL DEFAULT 0 COMMENT '该部位写法在这个病正文里出现几次',",
       "  `base_name` varchar(64) DEFAULT NULL COMMENT '病名快照，便于人工核对，不参与查询',",
       "  PRIMARY KEY (`id`),",
       "  UNIQUE KEY `uk_part_base` (`part_name`, `base_id`),",
       "  KEY `idx_part` (`part_name`)",
       ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='部位 -> 关联病（检索收窄用）';",
       "",
       "DELETE FROM `body_part_base`;",
       "",
       "INSERT INTO `body_part_base` (`part_name`, `base_id`, `hits`, `base_name`) VALUES"]
vals = ["  ('%s', %d, %d, '%s')" % (a, b, n, names[b].replace("'", ""))
        for a, b, n in sorted(rows, key=lambda x: (x[0], -x[2]))]
sql.append(",\n".join(vals) + ";")
sql.append("")
sql.append("SELECT part_name, COUNT(*) AS 关联病数 FROM body_part_base GROUP BY part_name ORDER BY 关联病数 DESC;")

open("D:/dev/ai-inquiry/db/body_part_base_20261125.sql", "w", encoding="utf-8").write("\n".join(sql))
print("已写 db/body_part_base_20261125.sql")

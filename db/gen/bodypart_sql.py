# -*- coding: utf-8 -*-
"""生成部位词表 SQL：kb_category 加 indexed 开关 + 建 body_part 分类 + 34 条锚点"""

# 锚点名, 别名（| 分隔）, 分组路径
PARTS = [
    # 头面 11（前额/巅顶/后枕 是头的细分）
    ("头",     "头|脑袋|脑瓜|头部",                          "部位词/头面/头"),
    ("前额",   "前额|额头|脑门|眉心|眉棱骨",                  "部位词/头面/头/细分"),
    ("巅顶",   "巅顶|头顶|百会|天灵盖",                       "部位词/头面/头/细分"),
    ("后枕",   "后脑勺|后脑|后枕|枕部",                       "部位词/头面/头/细分"),
    ("面",     "脸|面部|脸颊|脸蛋|脸面",                      "部位词/头面"),
    ("目",     "眼睛|眼|眼珠|眼眶|双目",                      "部位词/头面"),
    ("鼻",     "鼻子|鼻|鼻腔|鼻窍",                           "部位词/头面"),
    ("耳",     "耳朵|耳|耳道|耳内",                           "部位词/头面"),
    ("口腔",   "口腔|嘴|嘴巴|嘴里|口舌",                      "部位词/头面"),
    ("牙",     "牙|牙齿|牙床|牙龈|牙根",                      "部位词/头面"),
    ("咽",     "嗓子|嗓子眼|喉咙|咽喉|咽",                    "部位词/头面"),
    # 颈肩背 3
    ("颈项",   "脖子|脖颈|颈部|颈项|后脖子",                  "部位词/颈肩背"),
    ("肩",     "肩膀|肩|肩头|肩部",                           "部位词/颈肩背"),
    ("背",     "后背|背部|脊背|背",                           "部位词/颈肩背"),
    # 胸腹 6
    ("胸",     "胸口|胸前|胸膛|胸|胸脯",                      "部位词/胸腹"),
    ("胁",     "肋骨|两肋|肋叉子|胁肋|胁下|肋",                "部位词/胸腹"),
    ("脘",     "心口窝|心口|胃脘|胃|上腹|脘",                  "部位词/胸腹"),
    ("大腹",   "肚子|腹部|肚皮|大腹",                         "部位词/胸腹"),
    ("小腹",   "小肚子|小腹|少腹|下腹",                       "部位词/胸腹"),
    ("脐周",   "肚脐|肚脐眼|肚脐周围|脐周|脐",                "部位词/胸腹"),
    # 腰 1
    ("腰",     "腰杆子|后腰|腰眼|腰部|腰",                    "部位词/腰"),
    # 上肢 3（指 是 手 的细分）
    ("上肢",   "胳膊|手臂|上肢|双上肢",                       "部位词/上肢"),
    ("手",     "手掌|手心|手背|双手|手",                      "部位词/上肢/手"),
    ("指",     "手指|指头|指节|指",                           "部位词/上肢/手/细分"),
    # 下肢 7（足跟/足底/足趾 是 足 的细分）
    ("下肢",   "大腿|小腿|双腿|下肢|腿",                      "部位词/下肢"),
    ("膝",     "膝盖|膝关节|膝盖骨|膝",                       "部位词/下肢"),
    ("足",     "脚丫|脚板|脚掌|双足|脚|足",                   "部位词/下肢/足"),
    ("足跟",   "脚后跟|脚跟|脚后根|足跟",                     "部位词/下肢/足/细分"),
    ("足底",   "脚底|脚底板|脚心|足心|足底",                  "部位词/下肢/足/细分"),
    ("足趾",   "脚趾|脚趾头|脚指头|足趾",                     "部位词/下肢/足/细分"),
    ("踝",     "脚脖子|踝关节|脚踝|踝子骨|踝",                "部位词/下肢"),
    # 其他 4
    ("皮肤",   "皮肤|肌肤|肌表|表皮",                         "部位词/其他"),
    ("乳",     "乳房|奶子|乳",                                "部位词/其他"),
    ("全身",   "全身|浑身|周身|满身|遍身",                    "部位词/其他"),
]

assert len(PARTS) == 34, len(PARTS)

lines = []
lines.append("-- =============================================================================")
lines.append("-- 部位词表（2026-11-25）")
lines.append("--")
lines.append("-- 用途：患者说「我脚有点不舒服」，本地从原话里认出部位锚点「足」，")
lines.append("--       再用它收窄候选症状、收窄检索范围。部位不是症状，不参与判定与计分。")
lines.append("--")
lines.append("-- 存放：走知识库分类，复用后台现成的增删改查。")
lines.append("--       kb_category.indexed=0 表示「只给引擎读，不进向量库」——")
lines.append("--       不加这个开关，词表会被向量化，「搜脚」时以最高相似度命中词表本身。")
lines.append("--")
lines.append("-- 别名来源：symptom.oral（口语别称，有据）> 教材书面词 > 人工拟（待验证）")
lines.append("-- =============================================================================")
lines.append("")
lines.append("-- 1) 分类加开关（可重复执行）")
lines.append("SET @col := (SELECT COUNT(*) FROM information_schema.COLUMNS")
lines.append("             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'kb_category'")
lines.append("               AND COLUMN_NAME = 'indexed');")
lines.append("SET @sql := IF(@col = 0,")
lines.append("  'ALTER TABLE `kb_category` ADD COLUMN `indexed` TINYINT NOT NULL DEFAULT 1 "
             "COMMENT ''1=参与向量检索；0=只给引擎读，不入向量库''',")
lines.append("  'SELECT 1');")
lines.append("PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;")
lines.append("")
lines.append("-- 2) 建分类（全局，不挂某个病）")
lines.append("INSERT INTO `kb_category` (`name`, `code`, `regex`, `builtin`, `base_id`, "
             "`remark`, `sort`, `status`, `indexed`)")
lines.append("VALUES ('部位词', 'body_part', NULL, 0, NULL,")
lines.append("        '患者口语部位词 → 部位锚点。只给引擎读，不参与检索', 5, 1, 0)")
lines.append("ON DUPLICATE KEY UPDATE `remark` = VALUES(`remark`), `indexed` = 0, `status` = 1;")
lines.append("")
lines.append("SET @cat := (SELECT id FROM `kb_category` WHERE `code` = 'body_part');")
lines.append("")
lines.append("-- 3) 清旧条目再灌（重复跑不会翻倍）")
lines.append("DELETE FROM `kb_chunk` WHERE `category_id` = @cat;")
lines.append("")
lines.append("INSERT INTO `kb_chunk`")
lines.append("  (`doc_id`, `base_id`, `category_id`, `title`, `section_path`, `chunk_no`,")
lines.append("   `chunk_method`, `content`, `char_count`, `status`, `audit_status`, `embed_status`)")
lines.append("VALUES")
rows = []
for i, (name, aliases, path) in enumerate(PARTS, 1):
    al = aliases.replace("|", "，")
    rows.append("  (NULL, NULL, @cat, '%s', '%s', %d, 'bodypart', '%s', %d, 1, 1, 0)"
                % (name, path, i, al, len(al)))
lines.append(",\n".join(rows) + ";")
lines.append("")
lines.append("-- 4) 核对")
lines.append("SELECT c.id AS cat_id, c.name, c.indexed, COUNT(k.id) AS anchors")
lines.append("FROM `kb_category` c LEFT JOIN `kb_chunk` k ON k.category_id = c.id")
lines.append("WHERE c.code = 'body_part' GROUP BY c.id;")

open("D:/dev/ai-inquiry/db/body_part_20261125.sql", "w", encoding="utf-8").write("\n".join(lines))

# 同时导出一份 JSON 给 Java 端做离线校验用（不参与运行，只做对账）
import json
json.dump([{"name": n, "aliases": a.split("|"), "path": p} for n, a, p in PARTS],
          open("D:/dev/ai-inquiry/db/body_part_20261125.json", "w", encoding="utf-8"),
          ensure_ascii=False, indent=1)

total = sum(len(a.split("|")) for _, a, _ in PARTS)
print("锚点 %d 个，别名合计 %d 条" % (len(PARTS), total))
for n, a, p in PARTS[:6]:
    print("  %s（%s）← %s" % (n, p, "、".join(a.split("|"))))

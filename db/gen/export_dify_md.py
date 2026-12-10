"""把线上知识库导出成 Dify 能直接上传的 markdown。

一个病一个 .md，按教材章节分层（# 病名 / ## 章节），
这样 Dify 建库时选「按标题分段」，切出来的每一片天然带病名和章节。

用法：
    python export_dify_md.py <后台令牌>
输出：
    <项目>/kb-export/<病名>.md
"""
import json
import os
import sys
import urllib.parse
import urllib.request

HOST = "http://36.133.244.183:18080"
TOK = sys.argv[1]
OUT = os.path.join(os.path.dirname(os.path.dirname(os.path.dirname(
    os.path.abspath(__file__)))), "kb-export")

# 部位词表那类「只给引擎读、不进检索」的分类，不要导
SKIP_CATEGORY = {24}


def api(path, **params):
    q = urllib.parse.urlencode({"size": 200, **params})
    req = urllib.request.Request(f"{HOST}{path}?{q}",
                                 headers={"Authorization": f"Bearer {TOK}"})
    return json.load(urllib.request.urlopen(req, timeout=90))


def main():
    bases = api("/api/kb/bases").get("data") or []
    print(f"病 {len(bases)} 个")

    os.makedirs(OUT, exist_ok=True)
    total_chunks = 0
    written = 0

    for b in bases:
        bid, name = b["id"], (b.get("name") or "").strip()
        if not name:
            continue

        chunks, page = [], 1
        while True:
            r = api("/api/kb/chunks", baseId=bid, page=page).get("data") or {}
            recs = r.get("records") or []
            if not recs:
                break
            chunks.extend(recs)
            if len(chunks) >= (r.get("total") or 0):
                break
            page += 1

        # 只留正文类切片，且只要审核通过 + 启用的
        rows = [c for c in chunks
                if c.get("content")
                and int(c.get("categoryId") or 0) not in SKIP_CATEGORY
                and str(c.get("auditStatus")) == "1"
                and str(c.get("status")) == "1"]
        if not rows:
            continue
        # chunkNo 升序 = 正文在前、附录在后
        rows.sort(key=lambda c: int(c.get("chunkNo") or 0))

        lines = [f"# {name}", ""]
        if b.get("chapter"):
            lines += [f"> 教材位置：{b['chapter']}", ""]

        for c in rows:
            title = (c.get("title") or "").strip() or (c.get("categoryName") or "").strip()
            body = (c.get("content") or "").strip()
            # 正文首行常常就是标题本身，去掉避免重复
            if title and body.startswith(title):
                body = body[len(title):].lstrip("\n")
            lines += [f"## {title}", "", body, ""]

        path = os.path.join(OUT, f"{name}.md")
        with open(path, "w", encoding="utf-8") as f:
            f.write("\n".join(lines).rstrip() + "\n")
        written += 1
        total_chunks += len(rows)
        print(f"  {name:<8} {len(rows):>3} 段  {os.path.getsize(path)//1024:>4} KB")

    print(f"\n写出 {written} 个 md，合计 {total_chunks} 段 → {OUT}")


if __name__ == "__main__":
    main()

package com.aiinquiry.flow;

import com.aiinquiry.kb.entity.KbBase;
import com.aiinquiry.kb.entity.KbCategory;
import com.aiinquiry.kb.entity.KbChunk;
import com.aiinquiry.kb.mapper.KbBaseMapper;
import com.aiinquiry.kb.mapper.KbCategoryMapper;
import com.aiinquiry.kb.mapper.KbChunkMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 从知识库取材料。新流程里所有判别依据都从这里出，没有第二处数据源。
 *
 * <p>取法：按「知识库（一个病一个）+ 分类 code」组合过滤。分类按 code 不用 id，
 * 因为 id 是自增的、换库就变，而 code 被内置分类锁死（builtin=1 时不可改）。
 */
@Service
@RequiredArgsConstructor
public class KbMaterialService {

    private final KbBaseMapper baseMapper;
    private final KbCategoryMapper categoryMapper;
    private final KbChunkMapper chunkMapper;

    /**
     * 语义分类 → 分类中文名。
     *
     * <p>为什么不只认 code：各环境建库时间不同，code 可能是 {@code cat_11} 这种数字式，
     * 也可能是 {@code diagnosis} 这种语义式；更麻烦的是同一个 id 在不同库里指的是不同分类
     * （本地 11 是疾病概述，服务器 11 是诊断内容），所以 id 和 code 都不能当作对齐依据。
     * 中文名是人写的、跨库一致，先按 code 试、不中再按名字试。
     */
    private static final Map<String, List<String>> CATEGORY_ALIAS = Map.of(
            "disease_overview", List.of("disease_overview", "疾病概述"),
            "diagnosis", List.of("diagnosis", "诊断内容"),
            "syndrome_manifestation", List.of("syndrome_manifestation", "证型表现"),
            "differential", List.of("differential", "鉴别要点"),
            "care", List.of("care", "调护预防", "预防调护", "调护"),
            "redflag", List.of("redflag", "危险信号"),
            "department", List.of("department", "科室归属"));

    /** 分类 code → id，启动后第一次用才查，之后常驻 */
    private final Map<String, Integer> categoryCache = new ConcurrentHashMap<>();

    // ---------------------------------------------------------------- 病

    /** 全部知识库，每个通常对应一个病 */
    public List<KbBase> bases() {
        LambdaQueryWrapper<KbBase> q = new LambdaQueryWrapper<>();
        q.orderByAsc(KbBase::getSort).orderByAsc(KbBase::getId);
        return baseMapper.selectList(q);
    }

    public KbBase base(Integer baseId) {
        return baseId == null ? null : baseMapper.selectById(baseId);
    }

    /**
     * 哪些病的「概述 / 诊断」段里写过这个词。
     *
     * <p>这是「症状 → 病」的入口。鉴别段不认：那里出现别的病名很常见
     * （「与鼻渊鉴别」），拿它建索引会把无关的病拉进来。
     *
     * <p>概述优先于诊断：教材的概述第一句就是「X 是以 A、B、C 为主症的病证」，
     * 这是最干净的一张「症状 → 病」表。诊断标准里会捎带写别的病的表现
     * （「眩晕」的诊断里写着「排除中风」），拿它当主判据，光一个「头晕」
     * 就能拉出 15 个病，层一一屏只能问 6 条，剩下的全靠猜。
     */
    public List<Integer> basesMentioning(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return List.of();
        }
        String kw = keyword.trim();
        Integer overview = categoryId("disease_overview");
        if (overview != null) {
            List<Integer> hit = chunkMapper.findBaseIdsByKeyword(kw, List.of(overview));
            if (!hit.isEmpty()) {
                return hit;
            }
        }
        // 概述里一个都没提到，再退回诊断内容 —— 少数病的概述只写沿革不列症状
        Integer diagnosis = categoryId("diagnosis");
        if (diagnosis == null) {
            return List.of();
        }
        return chunkMapper.findBaseIdsByKeyword(kw, List.of(diagnosis));
    }

    /**
     * 一处命中：这个词在这个病里是「主症」还是只在「兼症句」里捎带提了一句。
     *
     * @param primary 至少有一处出现在主症句里
     * @param snippet 第一次命中的上下文，写留痕用
     */
    public record Mention(boolean primary, String snippet) {
    }

    /** 兼症句的标志词。出现在「等症」的列举里，说明这是次要表现，不是这个病的主症 */
    private static final List<String> SECONDARY_MARKS = List.of(
            "常有", "常伴", "伴有", "或见", "兼见", "兼有", "并见", "可伴", "可兼", "或有", "偶有");

    /** 命中点往前找句首时，最多回看多少字。教材的兼症列举句不会超过这个长度 */
    private static final int HEAD_SPAN = 40;

    /**
     * 哪些病的概述 / 诊断里写过这个词，并且标出「是主症还是兼症」。
     *
     * <p>跟 {@link #basesMentioning(String)} 同一套取材顺序（概述优先、没有再退诊断），
     * 差别只在带回了正文，能在句子层面判主次。
     *
     * <p>为什么必须判：教材诊断段是「1. 主症。2. 常有 A、B、C……等症。3. 诱因」这种结构，
     * 第 2 条整句都是兼症。只按字面命中，患者说「腰有点酸」，
     * 阳痿就会凭「常有……腰酸膝软……等症」进层一，然后模型只能拿勃起去分病。
     */
    public Map<Integer, Mention> mentions(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return Map.of();
        }
        String kw = keyword.trim();
        for (String cat : List.of("disease_overview", "diagnosis")) {
            Integer cid = categoryId(cat);
            if (cid == null) {
                continue;
            }
            List<KbChunk> rows = chunkMapper.findChunksByKeyword(kw, List.of(cid));
            if (rows.isEmpty()) {
                continue;
            }
            Map<Integer, Mention> out = new LinkedHashMap<>();
            for (KbChunk c : rows) {
                if (c.getBaseId() == null) {
                    continue;
                }
                Mention now = judge(c.getContent() == null ? "" : c.getContent(), kw);
                int id = c.getBaseId().intValue();
                Mention old = out.get(id);
                // 同一个病有多片（概述、诊断各一片）：只要有一处是主症句，就算主症
                if (old == null || (!old.primary() && now.primary())) {
                    out.put(id, now);
                }
            }
            return out;
        }
        return Map.of();
    }

    /** 扫一遍这段正文里所有出现位置，只要有一处不在兼症句里，就算主症命中 */
    private static Mention judge(String text, String kw) {
        int from = 0;
        boolean primary = false;
        String snippet = null;
        while (from <= text.length() - kw.length()) {
            int i = text.indexOf(kw, from);
            if (i < 0) {
                break;
            }
            if (!isSecondary(text, i)) {
                primary = true;
            }
            if (snippet == null) {
                snippet = around(text, i, kw.length());
            }
            from = i + kw.length();
        }
        return new Mention(primary, snippet == null ? "" : snippet);
    }

    /** 命中点所在的那一句，从句首到命中点之间有没有「常有 / 伴有 / 或见」这类标志 */
    private static boolean isSecondary(String text, int idx) {
        int start = idx;
        while (start > 0 && idx - start < HEAD_SPAN) {
            char c = text.charAt(start - 1);
            if (c == '。' || c == '；' || c == ';' || c == '！' || c == '？'
                    || c == '!' || c == '?' || c == '\n') {
                break;
            }
            start--;
        }
        String head = text.substring(start, idx);
        for (String m : SECONDARY_MARKS) {
            if (head.contains(m)) {
                return true;
            }
        }
        return false;
    }

    /** 命中处前后各截一段，留痕里能直接看出原文长什么样 */
    private static String around(String text, int idx, int len) {
        int from = Math.max(0, idx - 14);
        int to = Math.min(text.length(), idx + len + 14);
        String s = text.substring(from, to).replace("\n", " ").trim();
        return (from > 0 ? "…" : "") + s + (to < text.length() ? "…" : "");
    }

    // ---------------------------------------------------------------- 分类

    /**
     * 语义分类 → 实际的分类 id。
     *
     * <p>先按 code 精确找，找不到再按中文名找；两轮都空说明这个库没有这一类知识
     * （比如服务器上就没有「危险信号」分类），返回 null，调用方按空材料处理。
     */
    public Integer categoryId(String code) {
        Integer cached = categoryCache.get(code);
        if (cached != null) {
            return cached;
        }
        List<String> aliases = CATEGORY_ALIAS.getOrDefault(code, List.of(code));

        LambdaQueryWrapper<KbCategory> byCode = new LambdaQueryWrapper<>();
        byCode.in(KbCategory::getCode, aliases).last("limit 1");
        KbCategory row = categoryMapper.selectOne(byCode);

        if (row == null) {
            LambdaQueryWrapper<KbCategory> byName = new LambdaQueryWrapper<>();
            byName.in(KbCategory::getName, aliases).last("limit 1");
            row = categoryMapper.selectOne(byName);
        }
        if (row == null) {
            return null;
        }
        categoryCache.put(code, row.getId());
        return row.getId();
    }

    /** 分类编码改了或新建了分类，清一下缓存 */
    public void evictCategoryCache() {
        categoryCache.clear();
    }

    // ---------------------------------------------------------------- 切片

    /** 某个病、某一类知识的全部切片正文，按切片号排 */
    public List<KbChunk> chunks(Integer baseId, String categoryCode) {
        Integer catId = categoryId(categoryCode);
        if (baseId == null || catId == null) {
            return List.of();
        }
        LambdaQueryWrapper<KbChunk> q = new LambdaQueryWrapper<>();
        q.eq(KbChunk::getBaseId, baseId)
                .eq(KbChunk::getCategoryId, catId)
                .eq(KbChunk::getStatus, 1)
                .eq(KbChunk::getAuditStatus, 1)
                .orderByAsc(KbChunk::getChunkNo)
                .orderByAsc(KbChunk::getId);
        return chunkMapper.selectList(q);
    }

    /** 把某病某类的切片正文拼成一段，供提示词直接塞 */
    public String text(Integer baseId, String categoryCode) {
        List<KbChunk> rows = chunks(baseId, categoryCode);
        if (rows.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (KbChunk row : rows) {
            if (row.getContent() == null || row.getContent().isBlank()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append("\n\n");
            }
            sb.append(row.getContent().trim());
        }
        return sb.toString();
    }

    /**
     * 证型候选：取该病「证型表现」分类的全部切片，一片一个证型。
     *
     * <p>证型名从 {@code sectionPath} 末段取 —— 切片的章节路径最后一级就是证型名，
     * 不用再回查证候表。路径为空时退回用标题。
     */
    public List<FlowSession.Sx> syndromes(Integer baseId) {
        List<KbChunk> rows = chunks(baseId, "syndrome_manifestation");
        List<FlowSession.Sx> out = new ArrayList<>(rows.size());
        for (KbChunk row : rows) {
            String name = lastName(row.getSectionPath(), row.getTitle());
            out.add(new FlowSession.Sx(row.getId(), name, row.getContent()));
        }
        return out;
    }

    /**
     * 章节路径末段就是证型名，但教材里带「1.」「2.」这种本组内的排序号
     * （感冒分「常人感冒 1/2/3」和「虚体感冒 1/2/3」，同一个病里会出现两个 1）。
     * 这个号一带出来，留痕里就成了「2.风热犯表、3.暑湿伤表、2.阴虚感冒」，
     * 看着像编号错乱。判定用的是 chunkId，跟名字无关，所以这里直接去掉序号。
     */
    private String lastName(String sectionPath, String title) {
        String nm = null;
        if (sectionPath != null && !sectionPath.isBlank()) {
            String[] parts = sectionPath.split("/");
            for (int i = parts.length - 1; i >= 0; i--) {
                String p = parts[i].trim();
                if (!p.isEmpty()) {
                    nm = p;
                    break;
                }
            }
        }
        if (nm == null) {
            nm = title == null ? "" : title.trim();
        }
        return nm.replaceFirst("^\\s*\\d+\\s*[.．、]\\s*", "");
    }

    /**
     * 材料包：一次取齐某一层要喂给模型的全部原文。
     *
     * @param diseaseIds 候选病
     * @param codes      要取的分类 code
     * @return 按病分块的文本，块头带编号，供模型在 quote 里追溯
     */
    public String pack(List<Integer> diseaseIds, List<String> codes) {
        if (diseaseIds == null || diseaseIds.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Integer id : diseaseIds) {
            KbBase base = base(id);
            if (base == null) {
                continue;
            }
            sb.append("【疾病】编号 ").append(id).append(" 名称 ").append(base.getName()).append('\n');
            for (String code : codes) {
                String body = text(id, code);
                if (!body.isEmpty()) {
                    sb.append("  [").append(codeLabel(code)).append("] ").append(body).append('\n');
                }
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    /** 证型材料包：每片单独一块，块头带编号和证型名 */
    public String packSyndromes(List<FlowSession.Sx> pool) {
        StringBuilder sb = new StringBuilder();
        for (FlowSession.Sx sx : pool) {
            sb.append("【证型】编号 ").append(sx.getChunkId())
                    .append(" 名称 ").append(sx.getName()).append('\n')
                    .append(sx.getContent() == null ? "" : sx.getContent().trim())
                    .append("\n\n");
        }
        return sb.toString();
    }

    private String codeLabel(String code) {
        return switch (code) {
            case "disease_overview" -> "疾病概述";
            case "diagnosis" -> "诊断内容";
            case "differential" -> "鉴别要点";
            case "syndrome_manifestation" -> "证型表现";
            case "care" -> "调护预防";
            case "redflag" -> "危险信号";
            case "department" -> "科室归属";
            default -> code;
        };
    }

    /** 调护条目：按病取，教材就在这里统一写，不分证型 */
    public List<String> careItems(Integer baseId) {
        List<KbChunk> rows = chunks(baseId, "care");
        List<String> out = new ArrayList<>();
        for (KbChunk row : rows) {
            String c = row.getContent();
            if (c == null || c.isBlank()) {
                continue;
            }
            for (String line : c.split("[\\n。；;]")) {
                String s = line.replace("【", "").replace("】", "").trim();
                // 标题行（「预防调护」「调护」）不是条目，进结论段只会让患者看见一个孤零零的标签
                if (s.length() < 8 || s.contains("预防调护") || s.contains("调护预防")) {
                    continue;
                }
                out.add(s);
            }
        }
        return out;
    }

    /**
     * 危险信号：按病取「危险信号」分类的句子。
     *
     * <p>这里只取原文，不做判断。判断「要不要立刻停」是引擎的事。
     */
    public List<String> redFlags(Integer baseId) {
        List<KbChunk> rows = chunks(baseId, "redflag");
        List<String> out = new ArrayList<>();
        for (KbChunk row : rows) {
            String c = row.getContent();
            if (c == null || c.isBlank()) {
                continue;
            }
            for (String line : c.split("[\\n。；;]")) {
                String s = line.replace("【", "").replace("】", "").trim();
                if (s.length() < 8 || s.contains("危险信号")) {
                    continue;
                }
                out.add(s);
            }
        }
        return out;
    }

    /** 病名清单：知识库 id → 库名 */
    public Map<Integer, String> names() {
        Map<Integer, String> m = new LinkedHashMap<>();
        for (KbBase b : bases()) {
            m.put(b.getId(), b.getName());
        }
        return m;
    }
}

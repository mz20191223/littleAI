package com.aiinquiry.flow;

import com.aiinquiry.kb.entity.KbCategory;
import com.aiinquiry.kb.entity.KbChunk;
import com.aiinquiry.kb.mapper.KbCategoryMapper;
import com.aiinquiry.kb.mapper.KbChunkMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 部位锚点：患者说「脚」，认出「脚 → 足」。
 *
 * <p><b>为什么不用模型做这一步</b>：这是「这个词在不在固定集合里」的闭集判断，
 * 本地整词匹配必定正确，模型则可能编出词表里没有的说法。而且部位要写进溯源，
 * 「命中词表第 18 条的别名『脚』」这种结论可复核，「模型觉得是足部」不可复核。
 *
 * <p><b>部位不是症状</b>：它只用来（1）把患者的话复述回去、（2）收窄候选。
 * 不许进 {@code picked}、不许参与判定与计分 —— 否则「一句脚不舒服」会把
 * 整条链路带偏。
 *
 * <p><b>词表从哪来</b>：知识库里 code={@code body_part} 的分类，一条一个锚点，
 * {@code title} 是锚点名、{@code content} 是逗号分隔的别名、{@code section_path}
 * 表达层级（{@code 部位词/下肢/足} 的细分是 {@code 部位词/下肢/足/细分}）。
 * 后台改完要重启才生效，和改知识分类 code 是同一个代价。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BodyPartService {

    /** 词表所在的知识分类 code；改这个值等于换一份词表 */
    public static final String CATEGORY_CODE = "body_part";

    /** 子部位在 section_path 里的层级标记 */
    private static final String SUB_MARK = "/细分";

    /**
     * 单字别名的排除组合：前一个字或后一个字命中这里，就不当部位。
     *
     * <p>只对单字生效。双字以上别名歧义极少，不必逐个防。
     * 例：「骨头里」「木头」不算头，「足够」「不足」不算足，「手段」不算手。
     */
    private static final Map<String, String> SINGLE_BLOCK = Map.of(
            "头", "骨木石里外舌抬回念尽开手前后低点源两",
            "足", "够以十见有立充满知不",
            "手", "段工法帮对入续头指本",
            "面", "子方见表片全局前后地",
            "目", "的标前项录数题",
            "背", "包叛景后",
            "指", "导挥出南标",
            "脚", "本手");

    private final KbCategoryMapper categoryMapper;
    private final KbChunkMapper chunkMapper;

    /** 一个锚点 */
    public record Part(String name, String path, List<String> aliases) {
    }

    /** 一次命中：患者原话里的哪个词，对到哪个锚点 */
    public record Hit(String name, String alias, String path, int pos) {
    }

    private record Idx(String alias, Part part) {
    }

    private volatile List<Part> parts;
    private volatile List<Idx> index;

    // ---------------------------------------------------------------- 词表

    public List<Part> parts() {
        List<Part> p = parts;
        if (p == null) {
            synchronized (this) {
                p = parts;
                if (p == null) {
                    p = load();
                    parts = p;
                }
            }
        }
        return p;
    }

    private List<Part> load() {
        KbCategory cat = categoryMapper.selectOne(new LambdaQueryWrapper<KbCategory>()
                .eq(KbCategory::getCode, CATEGORY_CODE)
                .last("limit 1"));
        if (cat == null) {
            log.warn("部位词表未建：没有 code={} 的知识分类，部位识别本次不生效", CATEGORY_CODE);
            return List.of();
        }
        List<KbChunk> rows = chunkMapper.selectList(new LambdaQueryWrapper<KbChunk>()
                .eq(KbChunk::getCategoryId, cat.getId())
                .eq(KbChunk::getStatus, 1)
                .eq(KbChunk::getAuditStatus, 1)
                .orderByAsc(KbChunk::getChunkNo));
        List<Part> out = new ArrayList<>(rows.size());
        for (KbChunk c : rows) {
            List<String> al = splitAliases(c.getContent());
            if (al.isEmpty() && c.getTitle() != null) {
                al = List.of(c.getTitle());
            }
            out.add(new Part(c.getTitle(), c.getSectionPath(), al));
        }
        int n = out.stream().mapToInt(p -> p.aliases().size()).sum();
        log.info("部位词表就绪：{} 个锚点 / {} 条别名", out.size(), n);
        return out;
    }

    private static List<String> splitAliases(String content) {
        List<String> out = new ArrayList<>();
        if (content == null) {
            return out;
        }
        for (String s : content.split("[,，、|]")) {
            String t = s.trim();
            if (!t.isEmpty()) {
                out.add(t);
            }
        }
        return out;
    }

    private List<Idx> index() {
        List<Idx> idx = index;
        if (idx == null) {
            synchronized (this) {
                idx = index;
                if (idx == null) {
                    idx = new ArrayList<>();
                    for (Part p : parts()) {
                        for (String a : p.aliases()) {
                            idx.add(new Idx(a, p));
                        }
                    }
                    // 长的先扫：「脚后跟」不能被「脚」先吃掉，「小肚子」不能被「肚子」先吃掉
                    idx.sort(Comparator.comparingInt((Idx i) -> i.alias().length()).reversed());
                    index = idx;
                }
            }
        }
        return idx;
    }

    /** 后台改了词表要立即生效时调这里（重启也行） */
    public synchronized void refresh() {
        parts = null;
        index = null;
    }

    // ---------------------------------------------------------------- 匹配

    /**
     * 从原话里认出部位。按别名长度降序扫，位置不重叠，同一锚点只留第一次出现。
     *
     * <p>不做间隔匹配：部位词只有 1~3 个字，允许间隔会把「脚…疼…腰」误连成两个部位。
     */
    public List<Hit> match(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<Idx> idx = index();
        if (idx.isEmpty()) {
            return List.of();
        }
        List<int[]> taken = new ArrayList<>();
        List<Hit> hits = new ArrayList<>();
        for (Idx it : idx) {
            String a = it.alias();
            int from = 0;
            while (true) {
                int i = text.indexOf(a, from);
                if (i < 0) {
                    break;
                }
                int end = i + a.length();
                from = i + 1;
                if (a.length() == 1 && blocked(text, i, a)) {
                    continue;
                }
                if (overlaps(taken, i, end)) {
                    continue;
                }
                taken.add(new int[]{i, end});
                hits.add(new Hit(it.part().name(), a, it.part().path(), i));
                from = end;
            }
        }
        hits.sort(Comparator.comparingInt(Hit::pos));
        Map<String, Hit> uniq = new LinkedHashMap<>();
        for (Hit h : hits) {
            uniq.putIfAbsent(h.name(), h);
        }
        return new ArrayList<>(uniq.values());
    }

    private static boolean blocked(String text, int i, String alias) {
        String block = SINGLE_BLOCK.get(alias);
        if (block == null) {
            return false;
        }
        char pre = i > 0 ? text.charAt(i - 1) : 0;
        char post = i + 1 < text.length() ? text.charAt(i + 1) : 0;
        return (pre != 0 && block.indexOf(pre) >= 0) || (post != 0 && block.indexOf(post) >= 0);
    }

    private static boolean overlaps(List<int[]> taken, int s, int e) {
        for (int[] t : taken) {
            if (s < t[1] && e > t[0]) {
                return true;
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- 追问

    /** 该锚点的细分部位（前额/巅顶/后枕 之于 头，足跟/足底/足趾 之于 足） */
    public List<Part> subParts(String name) {
        Part self = parts().stream().filter(p -> p.name().equals(name)).findFirst().orElse(null);
        if (self == null || self.path() == null) {
            return List.of();
        }
        String prefix = self.path() + SUB_MARK;
        return parts().stream()
                .filter(p -> p.path() != null && p.path().startsWith(prefix))
                .filter(p -> !p.name().equals(name))
                .toList();
    }

    /**
     * 认不出症状时，把部位复述回去再往下问一句。
     *
     * <p>为什么不能沿用「您哪方面不舒服」：患者刚说了「脚」，系统回一句「您哪儿不舒服」，
     * 在他听来就是没在听。部位是有效信息，必须接住。
     */
    public String askText(Hit hit) {
        List<Part> subs = subParts(hit.name());
        if (!subs.isEmpty()) {
            String list = subs.stream()
                    .map(p -> p.aliases().isEmpty() ? p.name() : p.aliases().get(0))
                    .collect(Collectors.joining("、"));
            return "您说的「" + hit.alias() + "」我记下了——是" + list + "，还是整个" + hit.alias() + "？";
        }
        return "您说的「" + hit.alias() + "」我记下了——是疼、胀、麻、痒，还是别的感觉？";
    }

    /** 溯源里那一行：命中了哪条别名、落到哪个锚点 */
    public static String traceLine(List<Hit> hits) {
        return hits.stream()
                .map(h -> "「" + h.alias() + "」→" + h.name())
                .collect(Collectors.joining("、"));
    }
}

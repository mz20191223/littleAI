package com.aiinquiry.flow;

import lombok.Data;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 一次问诊的会话状态。存内存，不建表 —— 患者关掉页面就没了，
 * 落库的是最后的问诊记录，不是每一屏的中间态。
 *
 * <p>这个类只装状态，不含任何判断。判断全在 {@link FlowEngine}。
 */
@Data
public class FlowSession {

    private String id;

    private Integer userId;

    private Long memberId;

    /**
     * 当前阶段。
     *
     * <p>INTENT 判意图 → SYMPTOM 认症状 → DISEASE 病间鉴别 → SYNDROME 证型鉴别
     * → RESULT 出结论；ANSWER 是「调护 / 文献出处」这类直答，不进问诊。
     */
    private String stage;

    /** 意图编码，取自 intent 表 */
    private String intentCode;

    /** 意图名，用于兜底话术 */
    private String intentName;

    // ---------------------------------------------------------------- 对话

    /** 界面气泡：role=patient/doctor，text=内容 */
    private List<Turn> turns = new ArrayList<>();

    /** 给模型的多轮上下文（已问 + 已答），每轮重建，不长期累积原文 */
    private List<Map<String, String>> history = new ArrayList<>();

    // ---------------------------------------------------------------- 症状

    /** 认出并落地的症状：code + name */
    private List<Map<String, String>> picked = new ArrayList<>();

    /** 主诉之外被挂起的症状（另一条线），出结论或走不下去才回来 */
    private List<Map<String, String>> pending = new ArrayList<>();

    /**
     * 从患者原话里认出的部位锚点（名称，按出现顺序）。
     *
     * <p>只用于复述和收窄候选，<b>不进 picked、不参与判定</b>。患者说
     * 「脚不舒服」时，这里能留下「足」，才不会回一句「您哪方面不舒服」。
     */
    private List<String> bodyParts = new ArrayList<>();

    /** 命中锚点时的原话用词，复述要用患者自己的词（他说「脚」不要说「足」） */
    private String bodyPartAlias;

    // ---------------------------------------------------------------- 病

    /** 当前候选病：知识库 id → 病名。按 baseId 取材料，名字只用于展示 */
    private Map<Integer, String> diseasePool = new LinkedHashMap<>();

    /** 已排除的病，带排除依据。层二走死时要靠它回退重判 */
    private List<Excluded> excludedDiseases = new ArrayList<>();

    // ---------------------------------------------------------------- 证型

    /** 当前候选证型：名称 + 该证型切片正文（判别依据只从这里取） */
    private List<Sx> syndromePool = new ArrayList<>();

    /** 已排除的证型，带排除依据 */
    private List<Excluded> excludedSyndromes = new ArrayList<>();

    // ---------------------------------------------------------------- 证据

    /** 患者确认过的表现，每条都能对回原文。结论段的「依据」就是它 */
    private List<Evidence> evidences = new ArrayList<>();

    /** 当前这一屏的问题 */
    private Ask ask;

    /** 结论（stage=RESULT 时才有） */
    private Result result;

    /**
     * 链路留痕：这一步做了什么、凭哪句原文。
     *
     * <p>一条一行中文句子，写给人看（后台「工作流溯源」逐行铺开）。
     * 不记耗时、不记节点编号 —— 新流程没有固定节点，只有「判了、问了、排了、定了」。
     */
    private List<String> trace = new ArrayList<>();

    /**
     * 模型往来：每一次调模型，发出去的提示词和拿回来的原文，按顺序记。
     *
     * <p>只给后台调试页用。提示词里带着候选切片原文（一段段教材），
     * 患者端不该拿到，所以 {@code FlowVO.of(s)} 默认不带，走调试入口才装。
     *
     * <p>记「原文」而不是记「模型说了什么」：排查时最常遇到的是
     * 「提示词是不是没喂进去」「模型是不是多吐了一句话导致解析失败」，
     * 这两种都得看两端原样，中间摘要看不出来。
     */
    private List<LlmCall> llmCalls = new ArrayList<>();

    /**
     * 召回记录：每次「从资料库找依据」都把召回池和重排结果整份留下。
     *
     * <p>和 {@link LlmCall} 的分工：模型往返回答「模型看到了什么、回了什么」，
     * 这份回答「进模型之前，系统从库里捞到了什么、筛掉了什么」。只看前者会有一个盲区 ——
     * 模型答得没错但结论还是错的，问题就出在召回池里压根没有对的那段，或者重排把它筛掉了，
     * 这两种在提示词里只表现为「内容不对」，看不出是哪一环。
     *
     * <p>只给后台详情用，患者端不返回（里面有整段教材原文）。
     */
    private List<RagCall> ragCalls = new ArrayList<>();

    /** 本轮问了几次（含层一和层二），超过上限就止损 */
    private int rounds;

    /**
     * 已经出过确认屏没有。
     *
     * <p>只剩一个证型时先别急着下结论 —— 那个证型的依据往往只有一条，
     * 结论里就会出现「目前对上的还只有这一条」。这时再问一屏「这个证型另外几条
     * 特有表现您有没有」，勾了把依据补到两三条，不勾也不推翻原判断。
     * 只补一次，问完就出结论，不能变成无休止的确认。
     */
    private boolean confirmAsked;

    /**
     * 上过屏的原文片段。
     *
     * <p>确认屏去重要用它：患者第一屏看到「头痛像被扯着」没勾，就等于说过没有；
     * 再拿到确认屏问一遍，他要么觉得系统没记住，要么被引导着勾一条本来没有的表现。
     * 所以「问过」和「勾过」都得算，不能只看已经记成证据的那些。
     */
    private List<String> askedQuotes = new ArrayList<>();

    /**
     * 上过屏的选项文案（患者看到的那句）。
     *
     * <p>和原文分开存：模型换个说法问同一件事时，原文对得上、文案也对得上，
     * 混在一个池子里比会把「身上不出汗」和「无汗，头痛，肢体酸楚」当成两件事。
     */
    private List<String> askedLabels = new ArrayList<>();

    /**
     * 连着几句话都没认出症状。
     *
     * <p>「我要吃米饭」这种和症状无关的话，认不出是正常的，重问一遍就行；
     * 但要是连着三句都认不出，再问下去只是耗着患者（他会觉得系统坏了），
     * 该收口并提示转人工。
     */
    private int symMiss;

    private long createdAt = System.currentTimeMillis();

    private long lastActiveAt = System.currentTimeMillis();

    // ---------------------------------------------------------------- 嵌套

    @Data
    public static class Turn {
        private String role;
        private String text;

        public Turn() {
        }

        public Turn(String role, String text) {
            this.role = role;
            this.text = text;
        }
    }

    /**
     * 一次模型往返。
     *
     * <p>四个字段缺一不可：
     * <ul>
     *   <li>{@code prompt} —— 发出去的整段提示词。排查「候选切片有没有喂进去」就看它；</li>
     *   <li>{@code response} —— 模型原始返回，含代码块包裹、多余解释、解析失败的样子；</li>
     *   <li>{@code ms} —— 耗时，判断是慢在模型还是慢在本地查表；</li>
     *   <li>{@code note} —— 本地校验的结论（编号在不在表里、被丢掉了哪几条），
     *       它是「模型说的」和「系统用的」之间的那道差。</li>
     * </ul>
     */
    @Data
    public static class LlmCall {
        /** 第几次调用，从 1 开始，按发生顺序 */
        private int no;

        /** 这一步在干什么：判意图 / 认症状 / 出追问 / 组织结论 / 兜底话术 */
        private String purpose;

        /** 发出去的完整提示词 */
        private String prompt;

        /** 模型原始返回，未做任何清洗 */
        private String response;

        /** 这一趟花了几毫秒 */
        private long ms;

        /** 本地拿到返回之后做了什么校验、丢掉了什么 */
        private String note;

        /** 实际用的模型名（模型名可能在配置里被换过，事后要看当时用的哪个） */
        private String model;

        /** 输入 token，服务商报的数；-1 = 没返回 */
        private int promptTokens;

        /** 输出 token；-1 = 没返回 */
        private int completionTokens;

        /** 合计 token；-1 = 没返回 */
        private int totalTokens;

        /**
         * 这次调用对应溯源里的第几行（从 0 开始），没对上就是 null。
         *
         * <p>取的是「调用发生时 trace 已有几行」—— 引擎的写法是调完模型紧接着
         * 把结论追加成一行，所以这个数正好是那一行的下标。前台据此把往返原文
         * 直接挂在步骤下面，不用再按用途名去猜哪次调用属于哪一步。
         *
         * <p>用 Integer 不用 int：这一列是后加的，老记录反序列化出来没有这个键，
         * 默认成 0 的话所有老调用都会挤到第一行去。
         */
        private Integer traceIndex;
    }

    /**
     * 一次「召回 + 重排」的全过程。
     *
     * <p>三段都要留：召回池（捞到了什么）、每段粗排分（凭什么排这个顺序）、
     * 每段最终去向（进模型 / 被重排筛掉 / 粗排靠后没送去）。少了第三段，
     * 就看不出「这一段是因为重排判它不相干才丢的，还是根本没轮到它」。
     */
    @Data
    public static class RagCall {

        /** 第几次召回，从 1 开始 */
        private int no;

        /** 患者原话，也就是检索词 */
        private String query;

        /** 双路召回、按切片去重之后拿到几条 */
        private int recalled;

        /** BM25 这一路有没有参与（词表没建好时会退回单路） */
        private boolean bm25Used;

        /** 查询里哪几个词进了 BM25 词表 —— 召回没召到东西时，先看这里是不是切歪了 */
        private List<String> matchedTerms = new ArrayList<>();

        /** 重排自己的结论（含「一段都没留」时说的缺什么） */
        private String note;

        /** 召回 + 粗排 + 精排一共花了几毫秒 */
        private long ms;

        /** 召回池，按粗排顺序 */
        private List<Seg> segs = new ArrayList<>();

        /** 对应溯源第几行，前台据此挂到步骤下面；老记录没有，为 null */
        private Integer traceIndex;
    }

    /**
     * 召回池里的一段。
     *
     * <p>{@code state} 四档是本结构的重点：同样「没留下」，原因完全不同 ——
     * {@code cut} 是重排看过并判为不相干（模型的选择），
     * {@code below} 是粗排名次太靠后、根本没送去重排（本地打分的选择），
     * {@code over} 是重排留下了但超出 topK 条数上限（`RAG_TOP_K` 的选择）。
     * 排查时三者改法完全不同：改提示词 / 调粗排权重 / 调 topK。
     */
    @Data
    public static class Seg {

        public static final String KEPT = "kept";
        public static final String CUT = "cut";
        public static final String BELOW = "below";
        public static final String OVER = "over";

        private long chunkId;

        /** 融合后的原始名次，从 1 开始 */
        private int recallRank;

        /**
         * 稠密（向量）那一路的名次；null = 这一路没捞到它。
         *
         * <p>和 {@code bm25Rank} 一起看才能回答「这条是谁带进来的」：
         * 只有一个非空 = 那一路独占；两个都非空 = 两路都同意（最可靠）；
         * 都为空是不可能的（出现在池里必然至少被一路捞到）。
         */
        private Integer denseRank;

        /** 关键词（BM25）那一路的名次；null = 这一路没捞到它 */
        private Integer bm25Rank;

        private String baseName;

        private String sectionPath;

        private String categoryName;

        /** 融合分（两路名次算出来的，0~1） */
        private double rrf;

        /** 患者原话的实词命中率（0~1） */
        private double termHit;

        /** 知识类型先验：概述/辨证这类比调护更可能是答案 */
        private double catPrior;

        /** 主题集中度：同一本病在池里被捞到几次 */
        private double topicSupport;

        /** 粗排总分 */
        private double coarseScore;

        /** kept / cut / below */
        private String state;

        /** 精排给的名次；未进精排池或没被留下则为 null */
        private Integer llmRank;

        /** 原文片段，截断保存（整段太长，溯源里只要够认出是哪一段） */
        private String text;
    }

    /** 一条排除记录：谁被排除了、凭哪句原文、患者当时怎么答的 */
    @Data
    public static class Excluded {        private String target;
        private String quote;
        private String patientSaid;

        public Excluded() {
        }

        public Excluded(String target, String quote, String patientSaid) {
            this.target = target;
            this.quote = quote;
            this.patientSaid = patientSaid;
        }
    }

    /** 一个候选证型。content 是该片正文，选项的 quote 必须能在它里面找到 */
    @Data
    public static class Sx {
        private Long chunkId;
        private String name;
        private String content;

        public Sx() {
        }

        public Sx(Long chunkId, String name, String content) {
            this.chunkId = chunkId;
            this.name = name;
            this.content = content;
        }
    }

    /** 一条证据：患者说了什么、对应哪段原文、出自哪个候选 */
    @Data
    public static class Evidence {
        private String target;
        private String quote;
        private String patientSaid;
        private int round;

        public Evidence() {
        }

        public Evidence(String target, String quote, String patientSaid, int round) {
            this.target = target;
            this.quote = quote;
            this.patientSaid = patientSaid;
            this.round = round;
        }
    }

    /** 一屏问题 */
    @Data
    public static class Ask {
        private String stage;
        private String question;
        private List<Option> options = new ArrayList<>();
        /**
         * 这一屏是不是多选。
         *
         * <p>层二（辨证型）是多选：把每个候选用得上的表现同时摆出来，患者勾自己有的，
         * 没勾的才是「我没有」。单选只能表达「我更像谁」，表达不了「我哪几件有、哪几件没有」，
         * 而后者才是排除的依据。
         */
        private boolean multi;
        /**
         * 这一屏是「确认屏」。
         *
         * <p>层二已经收敛到一个证型，但依据还太薄。这时再列这个证型另外几条
         * 患者自己判断得了的表现：勾了加一条依据，不勾也不推翻 ——
         * 它和正常那一屏的区别就在这，所以答题处理必须分开，不能走排除逻辑。
         */
        private boolean confirm;
        /** 模型自己写的判断说明，只进留痕，不给患者看 */
        private String thinking;
        /** 校验失败时记在这里，方便排查，不影响患者 */
        private List<String> rejects = new ArrayList<>();
        /** 模型明确说分不开时置 true，本地据此走兜底 */
        private boolean unclear;
        /** 兜底话术（unclear 或材料不足时用） */
        private String fallback;
    }

    /** 一个选项。target 是病编号或证型名；quote 是原文片段 */
    @Data
    public static class Option {
        private String key;
        private String text;
        private String target;
        private String quote;
        /** 患者点「都不是」 */
        private boolean none;
        /** 患者点「说不好」 */
        private boolean unknown;

        public Option() {
        }

        public Option(String key, String text) {
            this.key = key;
            this.text = text;
        }
    }

    /** 结论。四块固定：是什么 / 凭什么 / 怎么办 / 何时就医 */
    @Data
    public static class Result {
        private String disease;
        private String syndrome;
        /** 患者向名称，可能为空（翻不出来的证型不硬翻） */
        private String patientName;
        /**
         * 同时存在的另一个证型（患者向名称），可空。
         *
         * <p>患者把两个证型的标志性表现都认了，这时不能硬判一个 ——
         * 两种可能确实同时在，医生面诊才分得清轻重主次。
         */
        private String secondary;
        private List<String> evidences = new ArrayList<>();
        private List<String> careItems = new ArrayList<>();
        private List<String> warnings = new ArrayList<>();
        private String disclaimer;
        /** 拼好的整段话。只给后台记录 / 对话回放用，不再给患者端排版 */
        private String text;
        /**
         * 结论卡片的分块。患者端按块渲染（小标题 + 列表），
         * 不再把一整段话铺成一坨 —— 一段话里既有「凭什么」又有「怎么办」，
         * 不分块患者读不出层级。
         */
        private List<Block> blocks = new ArrayList<>();
    }

    /**
     * 结论卡片的一块。
     *
     * <p>kind 决定表单：para 一段话 / list 带小标题的条目 / caution 需要留意的 /
     * note 语气放轻的备注。文案在服务端拼，前端只管排版，
     * 两边各写一份措辞迟早不对齐。
     */
    @Data
    public static class Block {
        public static final String PARA = "para";
        public static final String LIST = "list";
        public static final String CAUTION = "caution";
        public static final String NOTE = "note";

        private String kind;
        private String label;
        private String text;
        private List<String> items = new ArrayList<>();
        /** 列表要不要编号。调护是要照做的动作，编号比圆点更像清单 */
        private boolean ordered;

        public static Block para(String text) {
            Block b = new Block();
            b.setKind(PARA);
            b.setText(text);
            return b;
        }

        public static Block note(String text) {
            Block b = new Block();
            b.setKind(NOTE);
            b.setText(text);
            return b;
        }

        public static Block list(String label, List<String> items) {
            Block b = new Block();
            b.setKind(LIST);
            b.setLabel(label);
            b.setItems(items);
            return b;
        }

        public static Block steps(String label, List<String> items) {
            Block b = list(label, items);
            b.setOrdered(true);
            return b;
        }

        public static Block caution(String label, List<String> items) {
            Block b = list(label, items);
            b.setKind(CAUTION);
            return b;
        }
    }
}

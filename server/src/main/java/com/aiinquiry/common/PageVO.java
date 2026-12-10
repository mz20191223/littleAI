package com.aiinquiry.common;

import lombok.Data;

import java.util.List;

/**
 * 分页返回体。
 * <p>传了 page/size 时 records 只含当前页；不传时 records 是全量，total 等于 records.size()。</p>
 */
@Data
public class PageVO<T> {

    /** 总条数（不受分页影响） */
    private long total;

    /** 当前页数据 */
    private List<T> records;

    public static <T> PageVO<T> of(long total, List<T> records) {
        PageVO<T> r = new PageVO<>();
        r.total = total;
        r.records = records;
        return r;
    }

    /** 全量返回，不分页 */
    public static <T> PageVO<T> all(List<T> records) {
        return of(records == null ? 0 : records.size(), records);
    }

    /**
     * 拼分页尾巴，给 QueryWrapper.last() 用。
     * <p>page/size 都是 Integer，不存在注入风险。page 小于 1 按第 1 页；size 超过 500 按 500，防止一次拖出整表。</p>
     */
    public static String limit(Integer page, Integer size) {
        int p = (page == null || page < 1) ? 1 : page;
        int n = Math.min(size, 500);
        long offset = (long) (p - 1) * n;
        return "LIMIT " + offset + "," + n;
    }
}

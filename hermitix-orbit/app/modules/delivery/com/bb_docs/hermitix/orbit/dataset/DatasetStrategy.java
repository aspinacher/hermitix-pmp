package com.bb_docs.hermitix.orbit.dataset;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * **取值策略的选行纯函数**（16 册 §七 P1-5）：给定 free 行集合，按策略挑 N 行。
 *
 * <p>**纯函数**（无 DB / 无 IO）——并发安全由调用方的 CAS 循环兜（`DatasetHandler`），
 * 本函数只回答「挑哪些」。</p>
 *
 * <p>四策略语义（S-220 评审裁决，2026-11-13）：</p>
 * <ul>
 *   <li>`SEQUENTIAL`——free 按**序**取前 N（顺序指针语义）；</li>
 *   <li>`RANDOM`——free 里随机抽 N；</li>
 *   <li>`UNIQUE`——free 减去 **used**（发过的不再发，即使已归还）——可复用轨去重；</li>
 *   <li>`BY_FIELD`——free 里按**列值匹配**过滤后按序取前 N（匹配条件由调用方以谓词传入）。</li>
 * </ul>
 * 未知策略回落 SEQUENTIAL（与登记白名单回落同口径）。
 *
 * @author aspinacher
 * @since 2026-11-13
 */
public final class DatasetStrategy {

    private DatasetStrategy() {
    }

    /**
     * 按策略从 free 行里挑 N 行。
     *
     * @param strategy 取值策略（白名单四值，未知回落 SEQUENTIAL）
     * @param free     可领行号（升序；调用方从 states 算出）
     * @param used     曾被领用过的行号（UNIQUE 排除用；其余策略忽略）
     * @param n        要领的行数
     * @param match    BY_FIELD 的行匹配谓词（行号 → 是否命中；null = 不过滤）
     * @param random   随机源（RANDOM 用；测试传固定种子可复现）
     */
    public static List<Integer> select(String strategy, List<Integer> free, Set<Integer> used,
                                       int n, java.util.function.Predicate<Integer> match, Random random) {
        if (n <= 0 || free.isEmpty()) {
            return new ArrayList<>();
        }
        String s = strategy == null ? "SEQUENTIAL" : strategy;
        List<Integer> pool = new ArrayList<>(free);
        if ("BY_FIELD".equals(s) && match != null) {
            List<Integer> hit = new ArrayList<>();
            for (Integer idx : pool) {
                if (match.test(idx)) {
                    hit.add(idx);
                }
            }
            pool = hit;
        }
        List<Integer> out = new ArrayList<>();
        if ("RANDOM".equals(s)) {
            Set<Integer> chosen = new HashSet<>();
            List<Integer> copy = new ArrayList<>(pool);
            while (out.size() < n && !copy.isEmpty()) {
                int pick = random.nextInt(copy.size());
                out.add(copy.remove(pick));
            }
            return out;
        }
        if ("UNIQUE".equals(s)) {
            for (Integer idx : pool) {
                if (out.size() >= n) {
                    break;
                }
                if (!used.contains(idx)) {
                    out.add(idx);
                }
            }
            return out;
        }
        // SEQUENTIAL（默认）与 BY_FIELD 过滤后同形：按序取前 N
        for (Integer idx : pool) {
            if (out.size() >= n) {
                break;
            }
            out.add(idx);
        }
        return out;
    }
}

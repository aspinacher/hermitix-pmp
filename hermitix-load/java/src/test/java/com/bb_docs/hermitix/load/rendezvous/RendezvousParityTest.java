package com.bb_docs.hermitix.load.rendezvous;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 集合点的语义一致性测试。
 *
 * <p>期望值来自 Go 侧 {@code internal/rendezvous} 与
 * {@code internal/agent/rendezvous_e2e_test.go} 的判据。
 *
 * <p><b>一个记录在案的判断</b>：未装配集合点时 Go 选择"透视为成功"
 * （scriptrt.go:407），Java 也照做——我曾想改成抛错（理由是静默 no-op
 * 像假绿），但那会让同一脚本在两版行为分叉。保证真会齐靠的是引擎
 * <b>总是装配</b>，不是在这里报错。
 *
 * <p>集合点最容易错的两处，这里各有用例守着：
 * <ol>
 *   <li><b>代数隔离</b>：上一批被唤醒的用户不能跟着下一批再被放走；</li>
 *   <li><b>超时仍继续</b>：批次没到齐只记一笔超时，不能把压测打断——
 *       否则"并发没配够"会被误诊成"脚本报错"。</li>
 * </ol>
 */
class RendezvousParityTest {

    /** 到齐才放行：N 个线程都到了才一起过去。 */
    @Test
    void releasesWhenAllArrive() throws Exception {
        Point p = new Point(3, 5000);
        AtomicInteger released = new AtomicInteger();
        List<Thread> ts = new ArrayList<>();
        CountDownLatch done = new CountDownLatch(3);

        for (int i = 0; i < 3; i++) {
            Thread t = new Thread(() -> {
                if (p.waitFor() == Point.Outcome.RELEASED) {
                    released.incrementAndGet();
                }
                done.countDown();
            });
            ts.add(t);
            t.start();
        }
        assertTrue(done.await(10, TimeUnit.SECONDS), "3 人齐了就该放行");
        for (Thread t : ts) {
            t.join();
        }
        assertEquals(3, released.get(), "三人都应被放行");
        assertEquals(0, p.timeouts(), "到齐了不该有超时");
    }

    /** expected<=0 兜底成 1：用户忘配时不该让压测卡死。 */
    @Test
    void expectedZeroBecomesOne() {
        Point p = new Point(0, 5000);
        assertEquals(1, p.expected());
        assertEquals(Point.Outcome.RELEASED, p.waitFor(), "来多少都立即放行");
    }

    /** 人不够就超时放行，且超时被计数（重要的诊断线索）。 */
    @Test
    void timesOutWhenNotEnoughUsers() {
        Point p = new Point(10, 150); // 约定 10 人,只来 1 个
        long t0 = System.nanoTime();
        Point.Outcome out = p.waitFor();
        double elapsedMs = (System.nanoTime() - t0) / 1e6;

        assertEquals(Point.Outcome.TIMEOUT, out, "等不到就该超时返回,不能挂死");
        assertTrue(elapsedMs >= 100, "至少等满超时时间,实得 " + elapsedMs + "ms");
        assertEquals(1, p.timeouts(), "超时必须计数——这是'并发没配够'的证据");
    }

    /**
     * 超时后仍能继续用（集合点没被超时弄坏）。
     *
     * <p>这条守的是"超时不打断压测"：超时是<b>这一次没同时打出</b>，
     * 不是集合点失效。
     */
    @Test
    void usableAfterTimeout() {
        Point p = new Point(2, 100);
        assertEquals(Point.Outcome.TIMEOUT, p.waitFor());
        // 第二个用户到了,两人齐 → 放行
        AtomicInteger released = new AtomicInteger();
        Thread t = new Thread(() -> {
            if (p.waitFor() == Point.Outcome.RELEASED) {
                released.incrementAndGet();
            }
        });
        t.start();
        Point.Outcome mine = p.waitFor();
        try {
            t.join(5000);
        } catch (InterruptedException ignored) {
        }
        assertTrue(mine == Point.Outcome.RELEASED || released.get() == 1,
                "超时之后集合点应该还能正常用");
    }

    /**
     * <b>代数隔离</b>：上一批被唤醒的用户不跟着下一批再被放走。
     *
     * <p>这正是 generation 存在的理由。做法：约定 2 人，跑两批；
     * 慢用户（第一批被放行后马上再调一次）不该在第二批里立刻被放行。
     */
    @Test
    void generationPreventsSlowUserJoiningNextBatch() throws Exception {
        Point p = new Point(2, 3000);

        // 第一批:两个用户
        Thread a = new Thread(p::waitFor);
        Thread b = new Thread(p::waitFor);
        a.start();
        b.start();
        a.join(5000);
        b.join(5000);
        assertEquals(0, p.timeouts(), "第一批应整齐放行");

        // 第二批:只来一个人 → 必须超时,不能因为是"第二批的第一个"就放行
        Point.Outcome out = p.waitFor();
        assertEquals(Point.Outcome.TIMEOUT, out,
                "第二批只到 1 人时不该放行(说明代数没起隔离作用)");
        assertEquals(1, p.timeouts());
    }

    /** stop 唤醒所有等待者(否则残留等待者会挂到进程退出)。 */
    @Test
    void stopWakesWaiters() throws Exception {
        Point p = new Point(5, 0); // 0 = 无限等(危险配置)
        AtomicInteger stopped = new AtomicInteger();
        Thread t = new Thread(() -> {
            if (p.waitFor() == Point.Outcome.STOPPED) {
                stopped.incrementAndGet();
            }
        });
        t.start();
        Thread.sleep(120); // 让它先进到等待里
        p.stop();
        t.join(3000);
        assertFalse(t.isAlive(), "stop 必须唤醒等待者");
        assertEquals(1, stopped.get(), "被唤醒者应看到 STOPPED");

        assertEquals(Point.Outcome.STOPPED, p.waitFor(), "停止后再来也应立即返回");
    }

    /** Group：默认集合点记住首次的约定人数(人数不一致时不反复重建)。 */
    @Test
    void groupRemembersFirstExpected() throws Exception {
        Group g = new Group();
        g.setTimeout(200);
        AtomicInteger ok = new AtomicInteger();
        Thread t = new Thread(() -> {
            if (g.waitDefault(2) == Point.Outcome.RELEASED) {
                ok.incrementAndGet();
            }
        });
        t.start();
        Thread.sleep(80);
        // 第二次传了不同的人数(5):集合点应沿用首次的 2,于是这第二个人
        // 就让"2 人"到齐了 → 立即放行。若它按 5 重建,这里会超时。
        assertEquals(Point.Outcome.RELEASED, g.waitDefault(5),
                "人数不一致时应沿用首次约定(2),而不是按 5 重建——"
                        + "反复重建的现象是'有时等到有时等不到'");
        t.join(3000);
        assertEquals(1, ok.get(), "第一个人也该因到齐而被放行");
        assertEquals(2, g.stats().get(Group.DEFAULT_POINT_NAME).expected(),
                "统计里应仍是首次的约定人数");
    }

    /** Group：到齐后统计正确，且超时总数为 0。 */
    @Test
    void groupStatsAfterRelease() throws Exception {
        Group g = new Group();
        g.setTimeout(3000);
        AtomicInteger ok = new AtomicInteger();
        Thread t = new Thread(() -> {
            if (g.waitDefault(2) == Point.Outcome.RELEASED) {
                ok.incrementAndGet();
            }
        });
        t.start();
        Point.Outcome mine = g.waitDefault(2);
        t.join(5000);

        if (mine == Point.Outcome.RELEASED) {
            ok.incrementAndGet();
        }
        assertEquals(2, ok.get(), "两人都该被放行");
        assertEquals(0, g.totalTimeouts());
        Group.Stats st = g.stats().get(Group.DEFAULT_POINT_NAME);
        assertEquals(2, st.expected());
        assertEquals(0, st.waiting(), "放行后没有人在等");
        assertTrue(st.toString().contains("约定 2 人"), st.toString());
    }

    /** Group：stopAll 唤醒全部具名集合点。 */
    @Test
    void groupStopAllWakesEveryPoint() throws Exception {
        Group g = new Group();
        g.setTimeout(0); // 无限等
        Thread t1 = new Thread(() -> g.get("甲", 5).waitFor());
        Thread t2 = new Thread(() -> g.get("乙", 5).waitFor());
        t1.start();
        t2.start();
        Thread.sleep(120);
        g.stopAll();
        t1.join(3000);
        t2.join(3000);
        assertFalse(t1.isAlive() || t2.isAlive(), "两个集合点的等待者都该被唤醒");
    }

    /**
     * <b>超时必须抛错</b>（本轮因此判失败），与 Go 的 Lua 绑定一致。
     *
     * <p>这条是跨版本对照抓出来的：Go 的 {@code luaRendezvous} 是
     * {@code L.RaiseError("集合点等待失败: ...")}，于是"约定 8 人而只有
     * 4 个用户"时 Go 报 <b>100% 错误率</b>（4/4 轮 script_error）。
     * Java 一度让超时静默放行，同一场景报 <b>0%</b>——一次容量压测里
     * "跑得干净"和"根本跑不起来"是天壤之别。实测两版墙面耗时都是 30s、
     * 迭代都是 4，只有错误率不同，所以问题就出在这一处。
     */
    @Test
    void timeoutSurfacesAsErrorLikeGo() {
        com.bb_docs.hermitix.load.scriptrt.Runtime rt = new com.bb_docs.hermitix.load.scriptrt.Runtime(null);
        com.bb_docs.hermitix.load.rendezvous.Group g = new com.bb_docs.hermitix.load.rendezvous.Group();
        g.setTimeout(120); // 缩短超时,测试别等 30 秒
        rt.setRendezvousFunc(expected -> {
            if (g.waitDefault(expected) == Point.Outcome.TIMEOUT) {
                throw new IllegalStateException("集合点等待失败: 集合点等待超时");
            }
        });

        // 约定 2 人只来 1 个 → 超时 → 抛错(本轮记 script_error)
        // Runtime 会包一层上下文("集合点失败"),核心信息在 cause 里;
        // 关键是"必须抛"(本轮才会记 script_error),类型本身不影响判定。
        RuntimeException e = org.junit.jupiter.api.Assertions.assertThrows(
                RuntimeException.class,
                () -> rt.rendezvous(2, java.time.Duration.ofSeconds(1)));
        String all = e.getMessage() + " / "
                + (e.getCause() == null ? "" : e.getCause().getMessage());
        assertTrue(all.contains("集合点"), all);
        assertTrue(all.contains("超时"), all);
        assertEquals(1, g.totalTimeouts(), "超时次数要能统计出来(诊断依据)");
    }

    /**
     * 未装配集合点时<b>透视为成功</b>——这是 Go 侧的刻意语义，不是遗漏。
     *
     * <p>依据：{@code pkg/scriptrt/scriptrt.go:407} 与它的
     * {@code TestRendezvousNilIsTransparent}："单人压测场景没有等待对象，
     * 报错只会让脚本无谓失败"。
     *
     * <p>这里守的是两版契约一致：Java 若改成抛错，同一个脚本在两版就会
     * 一个成功一个失败——而两版共享的正是 docs 里的契约。引擎侧保证
     * 真会齐的办法是<b>总是装配</b>（Runner 无条件注入 Group），
     * 而不是靠这里报错。
     */
    @Test
    void runtimeRendezvousNilIsTransparent() {
        com.bb_docs.hermitix.load.scriptrt.Runtime rt = new com.bb_docs.hermitix.load.scriptrt.Runtime(null);
        // 不该抛:与 Go 的 TestRendezvousNilIsTransparent 同一判据
        rt.rendezvous(5, java.time.Duration.ofSeconds(1));

        // 装配后错误要透传(集合点超时不该被 Runtime 吞掉)
        rt.setRendezvousFunc(expected -> {
            throw new RuntimeException("集合点超时");
        });
        RuntimeException e = org.junit.jupiter.api.Assertions.assertThrows(
                RuntimeException.class,
                () -> rt.rendezvous(5, java.time.Duration.ofSeconds(1)));
        // Runtime 会包一层上下文("集合点失败"),原始原因在 cause 链里
        // ——与 Go 的直接透传略有差异(Java 侧包一层是为了让人一眼看出
        // 是集合点出的问题),但信息不丢。
        assertTrue(e.getMessage().contains("集合点"), e.getMessage());
        assertTrue(e.getCause() != null
                        && String.valueOf(e.getCause().getMessage()).contains("超时"),
                "原始原因必须在 cause 里: " + e);
    }
}
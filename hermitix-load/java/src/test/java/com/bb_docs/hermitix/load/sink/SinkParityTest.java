package com.bb_docs.hermitix.load.sink;

import com.bb_docs.hermitix.load.metrics.Bucket;
import com.bb_docs.hermitix.load.metrics.ErrKind;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * sink 的口径一致性测试（落盘形状 + 差分 + 分级背压）。
 *
 * <p>与其余 parity 测试同一条纪律：期望值来自 Go 侧实测
 * （tools/verify/verify_sinks 七个 sink 全上那一条）——
 * 落盘形状错了，事后复盘与 CI 比对拿到的就是另一个东西。
 */
class SinkParityTest {

    /**
     * diff 的口径：累计快照的差 = 该秒增量。
     *
     * <p>这是 Java 侧"共享累计桶 + 每秒 emit"模型与 Go 侧
     * "每轮小桶 + sink 按秒合并"模型的桥：两边 jsonl 的每行
     * 都必须是"这一秒发生了什么"，不是累计曲线。
     */
    @Test
    void diffIsPerSecondIncrement() {
        Bucket newer = new Bucket();
        newer.ts = 100;
        newer.iterations.set(120);
        newer.netMs.add(3.0);
        newer.netMs.add(5.0);

        Bucket older = new Bucket();
        older.iterations.set(50);
        older.netMs.add(4.0);

        Bucket inc = Buckets.diff(newer, older);
        assertEquals(100, inc.ts);
        assertEquals(70, inc.iterations.get(), "增量=120-50");
        assertEquals(1, inc.netMs.count, "count 取差:2-1");
        assertEquals(4.0, inc.netMs.sumMs, "sumMs 取差:8-4");
        // samples 取新桶的(近似样本,非精确全集——与 Go 的合并语义一致)
        assertEquals(2, inc.netMs.samples.size());
    }

    /** diff 不能出负值（计数回退/新一轮累计从零开始时的兜底）。 */
    @Test
    void diffNeverNegative() {
        Bucket newer = new Bucket(); // 全新一轮:累计归零
        newer.iterations.set(0);
        Bucket older = new Bucket();
        older.iterations.set(50);
        Bucket inc = Buckets.diff(newer, older);
        assertEquals(0, inc.iterations.get(), "回退时给 0 而不是 -50");
    }

    /** 事务的计数差:tx.errors 是懒建的空 map,别在这里 NPE。 */
    @Test
    void diffTxErrorsIncrement() {
        Bucket newer = new Bucket();
        newer.addTransaction("查询", 1.0, ErrKind.OK);
        newer.addTransaction("查询", 2.0, ErrKind.OK);
        newer.addTransaction("查询", 3.0, ErrKind.TRANSPORT_ERROR);

        Bucket older = new Bucket();
        older.addTransaction("查询", 1.0, ErrKind.OK);

        Bucket inc = Buckets.diff(newer, older);
        var tx = inc.tx.get("查询");
        assertNotNull(tx);
        assertEquals(2, tx.latencyStat.count, "该秒新增两次");
        var errs = tx.errorCounts();
        assertEquals(1, errs.get(ErrKind.OK), "ok 增量=2-1");
        assertEquals(1, errs.get(ErrKind.TRANSPORT_ERROR));
    }

    /** jsonl 落盘:一行一个增量桶,首行即第一秒。 */
    @Test
    void jsonlWritesOneLinePerBucket(@TempDir Path dir) throws Exception {
        JsonlSink s = new JsonlSink(dir.toString(), "t");
        Bucket b = new Bucket();
        b.ts = 1;
        b.iterations.set(10);
        s.write(b);
        s.close();

        Path p = dir.resolve("t.jsonl");
        assertTrue(Files.exists(p), "落盘了才叫 sink");
        List<String> lines = Files.readAllLines(p);
        assertEquals(1, lines.size());
        String line = lines.get(0);
        // 形状必须与 Go 的 jsonl 一致(字段名逐字)
        for (String key : new String[]{"\"ts\"", "\"iterations\"", "\"composeMs\"",
                "\"netMs\"", "\"errors\"", "\"tx\""}) {
            assertTrue(line.contains(key), "行里应有 " + key + ": " + line);
        }
    }

    /** json 终局快照:只有 Close 才写,且带 scenario/tps/elapsedSec。 */
    @Test
    void jsonWritesFinalOnly(@TempDir Path dir) throws Exception {
        JsonSink s = new JsonSink(dir.toString(), "t");
        Bucket b = new Bucket();
        b.iterations.set(1);
        s.write(b);
        assertFalse(Files.exists(dir.resolve("t.json")),
                "Write 不该落盘——逐秒覆写会让读取方不确定读到哪一刻");

        s.setSummary(newSummary("s1", 42));
        s.close();
        Path p = dir.resolve("t.json");
        assertTrue(Files.exists(p), "Close 必须落");
        String txt = Files.readString(p);
        for (String key : new String[]{"\"scenario\":\"s1\"", "\"tps\":", "\"elapsedSec\":"}) {
            assertTrue(txt.contains(key), "快照应有 " + key + ": " + txt);
        }
    }

    private static JsonSink.Summary newSummary(String name, int iters) {
        JsonSink.Summary sum = new JsonSink.Summary();
        sum.scenario = name;
        Bucket total = new Bucket();
        total.iterations.set(iters);
        sum.total = total;
        sum.tps = 21.0;
        sum.elapsedSec = 2.0;
        return sum;
    }

    /** Buffered 可靠级:慢消费者也不能丢数据（本地文件是复盘唯一凭据）。 */
    @Test
    void bufferedReliableNeverDrops() throws Exception {
        AtomicInteger seen = new AtomicInteger();
        Sink slow = new Sink() {
            @Override public String name() { return "slow"; }
            @Override public void write(Bucket b) {
                try { Thread.sleep(2); } catch (InterruptedException ignored) {}
                seen.incrementAndGet();
            }
            @Override public void close() {}
        };
        Buffered buf = new Buffered(slow, Buffered.Level.RELIABLE, 8);
        for (int i = 0; i < 200; i++) {
            Bucket b = new Bucket();
            b.iterations.set(1);
            buf.write(b);
        }
        buf.close();
        assertEquals(200, seen.get(), "可靠级:全部送达才允许返回");
        assertEquals(0, buf.statDropped());
        assertTrue(buf.statBlocked() > 0, "队列满时必有阻塞——背压生效的证据");
    }

    /** Buffered 尽力级:满了丢最旧的,且丢弃量可见。 */
    @Test
    void bufferedBestEffortDropsOldest() throws Exception {
        AtomicInteger seen = new AtomicInteger();
        Sink slow = new Sink() {
            @Override public String name() { return "slow"; }
            @Override public void write(Bucket b) {
                try { Thread.sleep(3); } catch (InterruptedException ignored) {}
                seen.incrementAndGet();
            }
            @Override public void close() {}
        };
        Buffered buf = new Buffered(slow, Buffered.Level.BEST_EFFORT, 4);
        for (int i = 0; i < 200; i++) {
            Bucket b = new Bucket();
            b.iterations.set(1);
            buf.write(b);
        }
        buf.close();
        assertTrue(buf.statDropped() > 0, "尽力级:满了必须丢,实丢 " + buf.statDropped());
        // 丢了多少必须让人知道,否则没人知道数据有缺口
        assertTrue(seen.get() + buf.statDropped() == 200,
                "送达+丢弃=产出,才对得上账");
    }
}
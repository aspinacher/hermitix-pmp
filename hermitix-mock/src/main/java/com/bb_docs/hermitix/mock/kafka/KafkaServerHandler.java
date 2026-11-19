package com.bb_docs.hermitix.mock.server.kafka;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Kafka wire 协议分发处理器（M03a）：
 * LengthFieldBasedFrameDecoder 解出的**整帧**（不含 size 前缀）→ 解请求头 →
 * 按 api_key 分发（18 ApiVersions / 3 Metadata / 0 Produce / 22 InitProducerId）→
 * 组响应（correlation_id + 体）→ size 前缀写回。
 *
 * <p>版本协商杠杆：ApiVersions 响应**声明低版本范围**（Metadata 0-1、Produce 0-3、
 * InitProducerId 0-3）——kafka-clients 会按「min(客户端支持, broker 声明)」自动降级，
 * 挡板只需实现声明范围内**一种**响应结构（诚实边界：压缩 record batch 仅支持
 * **gzip**（纯 JDK）；snappy/lz4/zstd 回 error 26；消费端 Fetch/消费组属 M03b）。
 */
class KafkaServerHandler extends SimpleChannelInboundHandler<ByteBuf> {

    private static final Logger log = LoggerFactory.getLogger(KafkaServerHandler.class);

    private final KafkaMessageStore store;
    private final KafkaOffsetStore offsets;
    private final KafkaGroupStore groups;

    KafkaServerHandler(KafkaMessageStore store) {
        this.store = store;
        this.offsets = new KafkaOffsetStore();
        this.groups = new KafkaGroupStore();
    }

    KafkaServerHandler(KafkaMessageStore store, KafkaOffsetStore offsets) {
        this.store = store;
        this.offsets = offsets;
        this.groups = new KafkaGroupStore();
    }

    KafkaServerHandler(KafkaMessageStore store, KafkaOffsetStore offsets, KafkaGroupStore groups) {
        this.store = store;
        this.offsets = offsets;
        this.groups = groups;
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, ByteBuf frame) {
        int apiKey = frame.readShort();
        int apiVersion = frame.readShort();
        int correlationId = frame.readInt();
        String clientId = KafkaWire.readString(frame);

        ByteBuf body = Unpooled.buffer();
        switch (apiKey) {
            case 18 -> apiVersions(apiVersion, body);
            case 3 -> metadata(apiVersion, frame, body);
            case 0 -> produce(apiVersion, frame, body);
            case 22 -> initProducerId(apiVersion, body);
            case 1 -> fetch(apiVersion, frame, body);          // M03b：消费
            case 8 -> offsetCommit(apiVersion, frame, body);   // M03b：提交偏移
            case 9 -> offsetFetch(apiVersion, frame, body);    // M03b：读偏移
            case 11 -> joinGroup(apiVersion, frame, body);     // M03d：加入组
            case 12 -> heartbeat(apiVersion, frame, body);     // M03d：心跳
            case 14 -> syncGroup(apiVersion, frame, body);     // M03d：同步分配
            case 13 -> leaveGroup(apiVersion, frame, body);    // M03d：离组
            default -> {
                log.warn("未支持的 Kafka API {}（版本 {}，clientId={}）——客户端应按 ApiVersions 声明降级", apiKey, apiVersion, clientId);
                body.writeShort(35);   // UNSUPPORTED_VERSION
            }
        }

        ByteBuf out = ctx.alloc().buffer();
        out.writeInt(correlationId);
        out.writeBytes(body);
        ByteBuf framed = ctx.alloc().buffer();
        framed.writeInt(out.readableBytes());
        framed.writeBytes(out);
        out.release();
        ctx.writeAndFlush(framed);
    }

    /** ApiVersions（key 18）：声明挡板支持的 API 与版本范围（客户端据此降级）。 */
    private void apiVersions(int apiVersion, ByteBuf out) {
        if (apiVersion > 1) {
            out.writeInt(0);   // throttle_time_ms（v2+ 结构）
        }
        out.writeShort(0);     // error_code = 0
        List<int[]> apis = List.of(
            new int[]{0, 0, 3},      // Produce
            new int[]{1, 0, 1},      // Fetch（M03b）
            new int[]{3, 0, 1},      // Metadata
            new int[]{8, 0, 2},      // OffsetCommit（M03b）
            new int[]{9, 0, 1},      // OffsetFetch（M03b）
            new int[]{11, 0, 2},     // JoinGroup（M03d）
            new int[]{12, 0, 3},     // Heartbeat（M03d）
            new int[]{13, 0, 3},     // LeaveGroup（M03d）
            new int[]{14, 0, 1},     // SyncGroup（M03d）
            new int[]{18, 0, 1},     // ApiVersions
            new int[]{22, 0, 3});    // InitProducerId
        out.writeInt(apis.size());
        for (int[] api : apis) {
            out.writeShort(api[0]);
            out.writeShort(api[1]);
            out.writeShort(api[2]);
        }
    }

    /** Metadata（key 3，v0-v1 响应）：单 broker（本挡板）+ 请求的 topic 全部自动注册、单分区。 */
    private void metadata(int apiVersion, ByteBuf frame, ByteBuf out) {
        List<String> requested = new ArrayList<>();
        int topicCount = frame.readInt();
        boolean all = topicCount < 0;
        for (int i = 0; i < (all ? 0 : topicCount); i++) {
            requested.add(KafkaWire.readString(frame));
        }
        List<String> topics = all ? store.topics() : requested;
        out.writeInt(1);       // brokers: 1 个
        out.writeInt(1);       // node_id
        KafkaWire.writeString(out, "localhost");
        out.writeInt(19092);   // port
        KafkaWire.writeString(out, null);   // rack = null（nullable string：int16 -1）
        out.writeInt(1);       // controller_id
        out.writeInt(topics.size());
        for (String topic : topics) {
            out.writeShort(0); // error_code = 0（自动注册：挡板无真 topic 校验）
            KafkaWire.writeString(out, topic);
            out.writeInt(1);   // partitions: 1 个
            out.writeShort(0); // partition error = 0
            out.writeInt(0);   // partition = 0（单分区）
            out.writeInt(1);   // leader = 1
            out.writeInt(1);   // replicas 数组 count=1
            out.writeInt(1);   //   └ 元素：node 1
            out.writeInt(1);   // isr 数组 count=1
            out.writeInt(1);   //   └ 元素：node 1
        }
    }

    /** Produce（key 0，v3）：解析 RecordBatch 取 value 入存储；应答 base_offset=0。 */
    private void produce(int apiVersion, ByteBuf frame, ByteBuf out) {
        KafkaWire.readString(frame);   // transactional_id（nullable，挡板不支持事务）
        frame.readShort();             // acks
        frame.readInt();               // timeout
        int topicCount = frame.readInt();
        if (apiVersion > 0) {
            out.writeInt(0);           // throttle_time_ms（v1+）
        }
        out.writeInt(topicCount);
        for (int t = 0; t < topicCount; t++) {
            String topic = KafkaWire.readString(frame);
            int partitionCount = frame.readInt();
            KafkaWire.writeString(out, topic);   // 响应结构：topic 名在前，partitions 数组在后
            out.writeInt(partitionCount);
            for (int p = 0; p < partitionCount; p++) {
                int partition = frame.readInt();
                int batchSize = frame.readInt();   // record_set 字节数
                int batchStart = frame.readerIndex();
                int error = 0;
                long baseOffset = 0;
                try {
                    parseRecordBatch(frame, topic, partition, batchStart + batchSize);
                } catch (Exception e) {
                    log.warn("Produce 解析失败（topic={}）: {}", topic, e.toString());
                    error = 26;   // UNSUPPORTED_COMPRESSION——按压缩不支持口径回
                }
                frame.readerIndex(batchStart + batchSize);   // 无论成败对齐到批次结束
                out.writeInt(partition);
                out.writeShort(error);
                out.writeLong(baseOffset);
                out.writeLong(-1);   // log_append_time = -1（挡板不改时间戳）
            }
        }
    }

    /**
     * 解析 RecordBatch（magic=2）的 records，把 value 逐条入存储。
     *
     * <p>**压缩支持（M03c 收尾，K-2 半边）**：attributes 低 3 位 codec——0=不压缩（直读）、
     * **1=gzip（纯 JDK 解压，零依赖）**；2/3/4（snappy/lz4/zstd）需第三方依赖，仍拒
     * （Produce 回 error 26）。压缩时 records 区域 = [recordCount 之后, batchEnd)，
     * 整体 gunzip 后按同一逐条格式解析（recordCount 说明解压流里的条数）。
     *
     * @param batchEnd 本批次在请求流中的结束下标（produce 的 batchSize 对齐点）
     */
    private void parseRecordBatch(ByteBuf frame, String topic, int partition, int batchEnd) {
        frame.readLong();    // baseOffset
        frame.readInt();     // batchLength
        frame.readInt();     // partitionLeaderEpoch
        int magic = frame.readByte() & 0xFF;
        if (magic != 2) {
            throw new IllegalStateException("仅支持 RecordBatch magic=2: " + magic);
        }
        frame.readInt();     // crc
        int attributes = frame.readShort() & 0xFFFF;
        int codec = attributes & 0x7;
        if (codec != 0 && codec != 1) {
            throw new IllegalStateException("压缩 codec 仅支持 gzip(1)（snappy/lz4/zstd 需第三方依赖，不支持）: " + codec);
        }
        frame.readInt();     // lastOffsetDelta
        frame.readLong();    // firstTimestamp
        frame.readLong();    // maxTimestamp
        frame.readLong();    // producerId
        frame.readShort();   // producerEpoch
        frame.readInt();     // baseSequence
        int recordCount = frame.readInt();
        if (codec == 0) {
            parseRecords(frame, topic, partition, recordCount);
            return;
        }
        // gzip 路径：records 区域整体解压后再逐条解析
        int compLen = batchEnd - frame.readerIndex();
        byte[] comp = new byte[compLen];
        frame.readBytes(comp);
        byte[] inflated = gzipInflate(comp);
        io.netty.buffer.ByteBuf rec = io.netty.buffer.Unpooled.wrappedBuffer(inflated);
        try {
            parseRecords(rec, topic, partition, recordCount);
        } finally {
            rec.release();
        }
    }

    /** gzip 解压（纯 JDK；失败按解析异常走 error 26 口径）。 */
    private static byte[] gzipInflate(byte[] comp) {
        try (var in = new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(comp))) {
            return in.readAllBytes();
        } catch (java.io.IOException e) {
            throw new IllegalStateException("gzip 解压失败: " + e.getMessage(), e);
        }
    }

    /** 逐条解析 records（uncompressed 与 gzip 解压流共用），value 入存储。 */
    private void parseRecords(io.netty.buffer.ByteBuf frame, String topic, int partition, int recordCount) {
        for (int i = 0; i < recordCount; i++) {
            KafkaWire.readVarint(frame);              // record 长度
            frame.readByte();                          // record attributes
            KafkaWire.readVarint(frame);               // timestampDelta
            KafkaWire.readVarint(frame);               // offsetDelta
            int keyLen = (int) KafkaWire.readVarint(frame);
            byte[] key = keyLen >= 0 ? new byte[keyLen] : null;
            if (key != null) {
                frame.readBytes(key);
            }
            int valueLen = (int) KafkaWire.readVarint(frame);
            byte[] value = valueLen >= 0 ? new byte[valueLen] : null;
            if (value != null) {
                frame.readBytes(value);
            } else {
                value = new byte[0];   // tombstone 记空
            }
            int headerCount = (int) KafkaWire.readVarint(frame);
            for (int hIdx = 0; hIdx < headerCount; hIdx++) {
                // 标准 Kafka record header：headerKeyLength(varint) + headerKey +
                // headerValueLength(varint) + headerValue——共两次 varint 读。
                // 原实现读了四次（keyLen 后多读一次、valueLen 后又多读一次），
                // kafka-clients 带 headers 的 produce 必然解析失败回 error 26
                // （补测首跑实测抓到，1.1.0 已发布代码的兼容性 bug）。
                int kLen = (int) KafkaWire.readVarint(frame);   // headerKeyLength
                if (kLen > 0) {
                    frame.readBytes(new byte[kLen]);
                }
                int vLen = (int) KafkaWire.readVarint(frame);   // headerValueLength
                if (vLen > 0) {
                    frame.readBytes(new byte[vLen]);
                }
            }
            store.append(topic, partition, key, value);
            log.info("Kafka 收到消息: topic={} partition={} valueLen={}", topic, partition, value.length);
        }
    }

    /** InitProducerId（key 22，v0-v3）：返回固定 producerId/epoch（幂等语义的最小满足）。 */
    private void initProducerId(int apiVersion, ByteBuf body) {
        if (apiVersion > 0) {
            body.writeInt(0);   // throttle_time_ms
        }
        body.writeShort(0);     // error_code = 0
        body.writeLong(1);      // producerId = 1
        body.writeShort(0);     // epoch = 0
    }

    // ===== M03b 消费端（Fetch / OffsetCommit / OffsetFetch） =====

    /**
     * OffsetCommit（key 8，v0-v2 请求）：记 group/topic/partition → offset。
     * 响应 v0：topics → partitions → error_code（无 throttle）。
     */
    private void offsetCommit(int apiVersion, ByteBuf frame, ByteBuf out) {
        String group = KafkaWire.readString(frame);
        if (apiVersion > 0) {
            frame.readInt();     // generation_id
            KafkaWire.readString(frame);   // member_id
        }
        int topicCount = frame.readInt();
        String[] topics = new String[topicCount];
        int[][] parts = new int[topicCount][];
        for (int t = 0; t < topicCount; t++) {
            topics[t] = KafkaWire.readString(frame);
            int pc = frame.readInt();
            parts[t] = new int[pc];
            for (int p = 0; p < pc; p++) {
                int partition = frame.readInt();
                long offset = frame.readLong();
                if (apiVersion > 2) {
                    KafkaWire.readString(frame);   // metadata（v4+）——忽略
                }
                offsets.commit(group, topics[t], partition, offset);
                parts[t][p] = partition;
            }
        }
        if (apiVersion > 0) {
            out.writeInt(0);   // throttle_time_ms（v1+）
        }
        out.writeInt(topicCount);
        for (int t = 0; t < topicCount; t++) {
            KafkaWire.writeString(out, topics[t]);
            out.writeInt(parts[t].length);
            for (int partition : parts[t]) {
                out.writeInt(partition);
                out.writeShort(0);   // error = 0
            }
        }
    }

    /** OffsetFetch（key 9，v0-v1 请求 v0-v1 响应）：返回 committed offset。 */
    private void offsetFetch(int apiVersion, ByteBuf frame, ByteBuf out) {
        String group = KafkaWire.readString(frame);
        int topicCount = frame.readInt();
        String[] topics = new String[topicCount];
        int[][] parts = new int[topicCount][];
        for (int t = 0; t < topicCount; t++) {
            topics[t] = KafkaWire.readString(frame);
            int pc = frame.readInt();
            parts[t] = new int[pc];
            for (int p = 0; p < pc; p++) {
                parts[t][p] = frame.readInt();
            }
        }
        long[][] found = new long[topicCount][];
        for (int t = 0; t < topicCount; t++) {
            found[t] = new long[parts[t].length];
            for (int p = 0; p < parts[t].length; p++) {
                found[t][p] = offsets.fetch(group, topics[t], parts[t][p]);
            }
        }
        if (apiVersion > 0) {
            out.writeInt(0);   // throttle_time_ms
        }
        out.writeInt(topicCount);
        for (int t = 0; t < topicCount; t++) {
            KafkaWire.writeString(out, topics[t]);
            out.writeInt(parts[t].length);
            for (int p = 0; p < parts[t].length; p++) {
                out.writeInt(parts[t][p]);
                out.writeLong(found[t][p]);
                out.writeShort(-1);   // metadata = null（v1+）
                out.writeShort(0);    // error = 0
            }
        }
    }

    /**
     * Fetch（key 1，v0-v1 请求/响应）：从存储读消息片，组**旧 MessageSet**（magic=1）。
     *
     * <p>v1 响应：throttle + topics → partitions → (partition, error, high_watermark,
     * message_set(bytes))。message_set 每条 = offset(8) + message_size(4) + [crc(4) +
     * magic(1) + attributes(1) + timestamp(8) + key + value]（CRC 已算，客户端会校验）。
     *
     * <p>语义边界（K-6）：offset = 消息在 topic 内的下标（简化，超限丢弃后重新连续）；
     * max_bytes 简化为「最多 maxMessages 条」（Fetch maxBytes 由客户端给，挡板只回小片）。
     */
    private void fetch(int apiVersion, ByteBuf frame, ByteBuf out) {
        frame.readInt();   // replica_id（v0-v1；挡板忽略）
        frame.readInt();   // max_wait_ms
        frame.readInt();   // min_bytes
        int topicCount = frame.readInt();
        String[] topics = new String[topicCount];
        int[][] parts = new int[topicCount][];
        long[][] fetchOffsets = new long[topicCount][];
        int[][] maxBytes = new int[topicCount][];
        for (int t = 0; t < topicCount; t++) {
            topics[t] = KafkaWire.readString(frame);
            int pc = frame.readInt();
            parts[t] = new int[pc];
            fetchOffsets[t] = new long[pc];
            maxBytes[t] = new int[pc];
            for (int p = 0; p < pc; p++) {
                parts[t][p] = frame.readInt();
                fetchOffsets[t][p] = frame.readLong();
                maxBytes[t][p] = frame.readInt();
            }
        }
        if (apiVersion > 0) {
            out.writeInt(0);   // throttle_time_ms（v1+）
        }
        out.writeInt(topicCount);
        for (int t = 0; t < topicCount; t++) {
            KafkaWire.writeString(out, topics[t]);
            out.writeInt(parts[t].length);
            for (int p = 0; p < parts[t].length; p++) {
                int partition = parts[t][p];
                long from = fetchOffsets[t][p];
                // 最多回 100 条（max_bytes 的简化：挡板回小片，客户端多轮拉取）
                List<KafkaMessageStore.StoredMessage> msgs =
                    store.fetch(topics[t], from, 100);
                long hw = store.count(topics[t]);
                out.writeInt(partition);
                out.writeShort(0);        // error = 0
                out.writeLong(hw);        // high_watermark
                byte[] set = messageSet(topics[t], from, msgs);
                out.writeInt(set.length);
                out.writeBytes(set);
                if (!msgs.isEmpty()) {
                    log.info("Kafka Fetch 下发: topic={} partition={} from={} 条数={}",
                        topics[t], partition, from, msgs.size());
                }
            }
        }
    }

    /** 组装旧 MessageSet（每条 = offset(8) + message(4) + message），message 含 CRC32。 */
    private static byte[] messageSet(String topic, long fromOffset,
                                     List<KafkaMessageStore.StoredMessage> msgs) {
        io.netty.buffer.ByteBuf set = io.netty.buffer.Unpooled.buffer();
        int i = (int) fromOffset;
        for (KafkaMessageStore.StoredMessage m : msgs) {
            io.netty.buffer.ByteBuf msg = io.netty.buffer.Unpooled.buffer();
            msg.writeByte(1);                          // magic = 1（带 timestamp 的旧格式）
            msg.writeByte(0);                          // attributes
            msg.writeLong(System.currentTimeMillis()); // timestamp
            writeNullableBytes(msg, m.key());
            writeNullableBytes(msg, m.value());
            byte[] msgArr = new byte[msg.readableBytes()];
            msg.getBytes(0, msgArr);
            msg.release();
            java.util.zip.CRC32 crc = new java.util.zip.CRC32();
            crc.update(msgArr);
            io.netty.buffer.ByteBuf entry = io.netty.buffer.Unpooled.buffer();
            entry.writeLong(i++);                      // offset
            entry.writeInt(4 + msgArr.length);         // message_size（crc+data）
            entry.writeInt((int) crc.getValue());      // crc
            entry.writeBytes(msgArr);
            byte[] e = new byte[entry.readableBytes()];
            entry.getBytes(0, e);
            entry.release();
            set.writeBytes(e);
        }
        byte[] out = new byte[set.readableBytes()];
        set.getBytes(0, out);
        set.release();
        return out;
    }

    private static void writeNullableBytes(io.netty.buffer.ByteBuf buf, byte[] data) {
        if (data == null) {
            buf.writeInt(-1);
            return;
        }
        buf.writeInt(data.length);
        buf.writeBytes(data);
    }

    // ===== M03d 消费组协调（JoinGroup / Heartbeat / SyncGroup / LeaveGroup） =====

    /**
     * JoinGroup（key 11，v0-v2）：单成员即 leader，generation 递增。
     * 订阅解析：从首成员的 metadata 里解析 topic 列表（新版 compact varint + 旧版 int32 双格式），
     * 失败则回落「全部已知 topic」（消费者侧会过滤）。
     */
    private void joinGroup(int apiVersion, ByteBuf frame, ByteBuf out) {
        String group = KafkaWire.readString(frame);
        frame.readInt();                    // session_timeout_ms
        String memberId = KafkaWire.readString(frame);
        KafkaWire.readString(frame);        // protocol_type
        int protocolCount = frame.readInt();
        byte[] firstMetadata = null;
        List<String> protocols = new ArrayList<>();
        List<byte[]> metadatas = new ArrayList<>();
        for (int i = 0; i < protocolCount; i++) {
            protocols.add(KafkaWire.readString(frame));
            int len = frame.readInt();
            byte[] m = new byte[len];
            frame.readBytes(m);
            metadatas.add(m);
            if (firstMetadata == null) {
                firstMetadata = m;
            }
        }
        if (memberId == null || memberId.isEmpty()) {
            memberId = group + "-1";   // 简化：空 member_id 直接分配（真协议需消费组管理器代发）
        }
        long gen = groups.join(group, memberId);
        String leader = groups.leader(group);
        List<String> subscribed = parseSubscription(firstMetadata);
        if (subscribed.isEmpty()) {
            subscribed = store.topics();
        }

        if (apiVersion > 1) {
            out.writeInt(0);   // throttle_time_ms（v2+）
        }
        out.writeShort(0);     // error = 0
        out.writeInt((int) gen);
        KafkaWire.writeString(out, protocols.isEmpty() ? "consumer" : protocols.get(0));
        KafkaWire.writeString(out, leader);
        KafkaWire.writeString(out, memberId);
        out.writeInt(1);       // members：1 个（本挡板单成员视为全员）
        KafkaWire.writeString(out, memberId);
        out.writeInt(firstMetadata != null ? firstMetadata.length : 0);
        if (firstMetadata != null) {
            out.writeBytes(firstMetadata);
        }
        log.info("Kafka 消费组加入: group={} member={} gen={} 订阅={}", group, memberId, gen, subscribed);
    }

    /** SyncGroup（key 14，v0-v1）：把「该成员订阅的 topic 全部分区 0」assign 给它。 */
    private void syncGroup(int apiVersion, ByteBuf frame, ByteBuf out) {
        String group = KafkaWire.readString(frame);
        frame.readInt();     // generation_id
        KafkaWire.readString(frame);   // member_id（leader 忽略，直接用自己的分配）
        int assignCount = frame.readInt();
        byte[] leaderMetadata = null;
        for (int i = 0; i < assignCount; i++) {
            KafkaWire.readString(frame);   // member_id
            int len = frame.readInt();
            byte[] m = new byte[len];
            frame.readBytes(m);
            if (leaderMetadata == null) {
                leaderMetadata = m;
            }
        }
        List<String> subscribed = parseSubscription(leaderMetadata);
        if (subscribed.isEmpty()) {
            subscribed = store.topics();
        }

        if (apiVersion > 0) {
            out.writeInt(0);
        }
        out.writeShort(0);          // error = 0
        KafkaWire.writeString(out, "consumer");   // protocol_type
        byte[] assignment = buildAssignment(subscribed);
        out.writeInt(assignment.length);
        out.writeBytes(assignment);
        log.info("Kafka 消费组同步: group={} 分配 topic={}", group, subscribed);
    }

    /** Heartbeat（key 12，v0-v3）：恒定 0（无 rebalance 校验）。 */
    private void heartbeat(int apiVersion, ByteBuf frame, ByteBuf out) {
        KafkaWire.readString(frame);   // group
        frame.readInt();               // generation_id
        KafkaWire.readString(frame);   // member_id
        if (apiVersion > 0) {
            out.writeInt(0);   // throttle_time_ms
        }
        out.writeShort(0);     // error = 0
    }

    /** LeaveGroup（key 13，v0-v3）：摘除成员。 */
    private void leaveGroup(int apiVersion, ByteBuf frame, ByteBuf out) {
        String group = KafkaWire.readString(frame);
        KafkaWire.readString(frame);   // member_id
        if (apiVersion >= 3) {
            int memberCount = frame.readInt();
            for (int i = 0; i < memberCount; i++) {
                KafkaWire.readString(frame);
            }
        }
        if (apiVersion > 0) {
            out.writeInt(0);   // throttle_time_ms
        }
        out.writeShort(0);     // error = 0
        log.info("Kafka 消费组离组: group={}", group);
    }

    /**
     * 组**assignment**（旧版 ConsumerProtocol）：version(2) + topics(string + partitions int32 数组)。
     * 每个订阅 topic 分 **partition 0**（K-3 单分区模型）。
     */
    private static byte[] buildAssignment(List<String> topics) {
        io.netty.buffer.ByteBuf b = io.netty.buffer.Unpooled.buffer();
        b.writeShort(0);              // version
        b.writeInt(topics.size());
        for (String t : topics) {
            byte[] tb = t.getBytes(StandardCharsets.UTF_8);
            b.writeShort(tb.length);
            b.writeBytes(tb);
            b.writeInt(1);            // partitions: [0]
            b.writeInt(0);
        }
        b.writeShort(-1);             // user_data = null
        byte[] out = new byte[b.readableBytes()];
        b.getBytes(0, out);
        b.release();
        return out;
    }

    /**
     * 从 subscription metadata 解析 topic 列表（新版 compact：version 1 字节 +
     * topics_count varint + user_data len varint + compact strings）。
     * 解析不出返回空表（调用方回落「全部已知 topic」）。
     */
    private static List<String> parseSubscription(byte[] metadata) {
        if (metadata == null || metadata.length < 4) {
            return List.of();
        }
        io.netty.buffer.ByteBuf b = io.netty.buffer.Unpooled.wrappedBuffer(metadata);
        try {
            b.readByte();   // frame version（compact header 前的 version 字段，1 字节）
            KafkaWire.readVarint(b);   // topics_count
            KafkaWire.readVarint(b);   // user_data_len (usually 0xFFFFFFFF for null)
            int count = (int) KafkaWire.readVarint(b);
            List<String> out = new ArrayList<>();
            for (int i = 0; i < count && i < 1000; i++) {
                int len = (int) KafkaWire.readVarint(b) - 1;
                out.add(b.readCharSequence(Math.max(0, len), StandardCharsets.UTF_8).toString());
            }
            return out;
        } catch (RuntimeException e) {
            return List.of();   // 解析不出 → 调用方回落「全部已知 topic」
        } finally {
            b.release();
        }
    }
}

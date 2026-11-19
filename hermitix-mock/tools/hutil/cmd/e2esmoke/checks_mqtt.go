package e2esmoke

import (
	"bytes"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"net"
	"time"
)

// checkMQTT mqttServer（M11，第八项）：真起 --mode=mqttServer，用手工构造的
// MQTT 3.1.1 wire 字节（**不依赖任何 MQTT 客户端库**——离线约束，字节序列与
// MqttProtocolTest 单测逐字节同源）验 broker 最小集：
//
//	CONNECT → CONNACK（rc=0）
//	SUBSCRIBE → SUBACK（packetId 回显 + granted qos=0）
//	PUBLISH（QoS0）→ 发布者自己也是订阅者 ⇒ 收到完整帧（topic+payload）
//	PINGREQ → PINGRESP（0xD0 0x00）
//
// 一条连接完成订阅+发布（broker 扇给全部匹配订阅者、含自己——Java 侧
// MqttProtocolTest 同口径），断言密度最大化。
func checkMQTT(results *[]result) {
	r := start("mqttServer", mqttPort, results)
	if r == nil {
		return
	}
	defer r.stop()

	if !waitPort(mqttPort, waitPortDefault) {
		*results = append(*results, result{"MQTT 端口监听", false, fmt.Sprintf("%d 未监听", mqttPort)})
		return
	}
	*results = append(*results, result{"MQTT 端口监听", true, fmt.Sprintf("%d 在听", mqttPort)})

	if !waitLog("mqttServer", "组件启动", waitLogDefault) {
		*results = append(*results, result{"MQTT 模式就绪", false, "未见组件启动日志"})
		return
	}
	*results = append(*results, result{"MQTT 模式就绪", true, "日志含『组件启动』"})

	conn, err := net.DialTimeout("tcp", fmt.Sprintf("127.0.0.1:%d", mqttPort), 5*time.Second)
	if err != nil {
		*results = append(*results, result{"MQTT 连接", false, err.Error()})
		return
	}
	defer conn.Close()

	// 1) CONNECT → CONNACK：固定头 0x20、剩余长度 2、session present=0、rc=0
	if err := mqttWrite(conn, mqttConnect("smoke-c")); err != nil {
		*results = append(*results, result{"MQTT 连接", false, err.Error()})
		return
	}
	frame, err := mqttRead(conn, 5*time.Second)
	if err != nil || len(frame) < 4 {
		*results = append(*results, result{"MQTT 连接", false, fmt.Sprintf("读 CONNACK 失败: %v", err)})
		return
	}
	okConnack := frame[0] == 0x20 && frame[1] == 2 && frame[2] == 0 && frame[3] == 0
	*results = append(*results, result{"MQTT 连接（CONNACK rc=0）", okConnack,
		fmt.Sprintf("帧=% X", frame[:4])})
	if !okConnack {
		return
	}

	// 2) SUBSCRIBE sensors/smoke → SUBACK：0x90 + packetId 回显 + granted qos=0
	if err := mqttWrite(conn, mqttSubscribe(7, "sensors/smoke")); err != nil {
		*results = append(*results, result{"MQTT 订阅", false, err.Error()})
		return
	}
	subAck, err := mqttRead(conn, 5*time.Second)
	if err != nil || len(subAck) < 5 {
		*results = append(*results, result{"MQTT 订阅", false, fmt.Sprintf("读 SUBACK 失败: %v", err)})
		return
	}
	okSub := subAck[0] == 0x90 && subAck[2] == 0 && subAck[3] == 7 && subAck[4] == 0
	*results = append(*results, result{"MQTT 订阅（SUBACK 回显）", okSub,
		fmt.Sprintf("帧=% X", subAck[:5])})
	if !okSub {
		return
	}

	// 3) PUBLISH sensors/smoke「24.5」→ 本连接（也是订阅者）收到完整 PUBLISH 帧
	if err := mqttWrite(conn, mqttPublish("sensors/smoke", "24.5")); err != nil {
		*results = append(*results, result{"MQTT 发布扇出", false, err.Error()})
		return
	}
	msg, err := mqttRead(conn, 5*time.Second)
	if err != nil {
		*results = append(*results, result{"MQTT 发布扇出", false, err.Error()})
		return
	}
	topic, payload, ok := mqttParsePublish(msg)
	okFan := ok && topic == "sensors/smoke" && payload == "24.5"
	*results = append(*results, result{"MQTT 发布扇出（PUBLISH 完整帧）", okFan,
		fmt.Sprintf("topic=%s payload=%s", topic, detail(payload, 40))})

	// 4) PINGREQ → PINGRESP（0xD0 0x00）
	if err := mqttWrite(conn, []byte{0xC0, 0x00}); err == nil {
		pong, perr := mqttRead(conn, 5*time.Second)
		okPing := perr == nil && len(pong) == 2 && pong[0] == 0xD0 && pong[1] == 0x00
		*results = append(*results, result{"MQTT PINGREQ→PINGRESP", okPing,
			fmt.Sprintf("帧=% X err=%v", pong, perr)})
	} else {
		*results = append(*results, result{"MQTT PINGREQ→PINGRESP", false, err.Error()})
	}
}

// ===== MQTT wire 构造（与 MqttProtocolTest 同源：固定头 + remLen varint + 可变头/payload）=====

// mqttConnect CONNECT：0x10 + 2(len("MQTT"))+1(level4)+1(flags:clean)+2(keepalive)+
//
//	2+len(clientId)——clean session，无 will/凭证。
func mqttConnect(clientId string) []byte {
	var b bytes.Buffer
	b.WriteByte(0x10)
	remStart := b.Len()
	b.WriteByte(0)
	mqttString(&b, "MQTT")
	b.WriteByte(4)
	b.WriteByte(2)
	b.WriteByte(30)
	b.WriteByte(0)
	mqttString(&b, clientId)
	rem := b.Len() - remStart - 1
	buf := b.Bytes()
	buf[remStart] = byte(rem)
	return buf
}

// mqttSubscribe SUBSCRIBE：0x82 + packetId + (filter + qos0)。
func mqttSubscribe(packetId int, filter string) []byte {
	var b bytes.Buffer
	b.WriteByte(0x82)
	remStart := b.Len()
	b.WriteByte(0)
	var pid [2]byte
	binary.BigEndian.PutUint16(pid[:], uint16(packetId))
	b.Write(pid[:])
	mqttString(&b, filter)
	b.WriteByte(0)
	rem := b.Len() - remStart - 1
	buf := b.Bytes()
	buf[remStart] = byte(rem)
	return buf
}

// mqttPublish PUBLISH QoS0：0x30 + topic + payload。
func mqttPublish(topic, payload string) []byte {
	var b bytes.Buffer
	b.WriteByte(0x30)
	remStart := b.Len()
	b.WriteByte(0)
	mqttString(&b, topic)
	b.WriteString(payload)
	rem := b.Len() - remStart - 1
	buf := b.Bytes()
	buf[remStart] = byte(rem)
	return buf
}

// mqttString MQTT 字符串：int16 长度前缀 + UTF-8。
func mqttString(b *bytes.Buffer, s string) {
	var l [2]byte
	binary.BigEndian.PutUint16(l[:], uint16(len(s)))
	b.Write(l[:])
	b.WriteString(s)
}

// mqttWrite 写一帧。
func mqttWrite(conn net.Conn, frame []byte) error {
	_ = conn.SetWriteDeadline(time.Now().Add(5 * time.Second))
	_, err := conn.Write(frame)
	return err
}

// mqttRead 读一帧：解析剩余长度 varint 后按声明长度收完。
func mqttRead(conn net.Conn, timeout time.Duration) ([]byte, error) {
	_ = conn.SetReadDeadline(time.Now().Add(timeout))
	head := make([]byte, 2)
	if _, err := io.ReadFull(conn, head); err != nil {
		return nil, err
	}
	rem := int(head[1])
	// MQTT 剩余长度 varint 可多字节；冒烟用的帧都 <128，单字节即够。
	// 若将来构造大帧，这里要按协议展开 7 位组。
	if rem&0x80 != 0 {
		return nil, errors.New("多字节 varint 未实现（冒烟用帧均 <128）")
	}
	body := make([]byte, rem)
	if _, err := io.ReadFull(conn, body); err != nil {
		return nil, err
	}
	return append(head, body...), nil
}

// mqttParsePublish 解 PUBLISH（0x3x）帧：varint 后 topic(2 前缀)+payload。
func mqttParsePublish(frame []byte) (topic, payload string, ok bool) {
	if len(frame) < 4 || frame[0]&0xF0 != 0x30 {
		return "", "", false
	}
	i := 1
	for i < len(frame) && frame[i]&0x80 != 0 {
		i++
	}
	bodyAt := i + 1
	if bodyAt+2 > len(frame) {
		return "", "", false
	}
	tLen := int(binary.BigEndian.Uint16(frame[bodyAt : bodyAt+2]))
	payloadAt := bodyAt + 2 + tLen
	if payloadAt > len(frame) {
		return "", "", false
	}
	return string(frame[bodyAt+2 : payloadAt]), string(frame[payloadAt:]), true
}

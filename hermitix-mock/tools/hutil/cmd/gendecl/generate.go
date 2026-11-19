package gendecl

import (
	"encoding/base64"
	"encoding/json"
	"fmt"
	"sort"
	"strings"
)

// RESERVED 响应里**不**照抄的保留头（长度/连接语义由引擎掌管，见《05》§3.4 同趣）。
//
// 照抄会让挡板声明的 Content-Length 与真实体冲突——引擎自己算，脚本设了也忽略。
var RESERVED = map[string]bool{
	"content-length":    true,
	"connection":        true,
	"transfer-encoding": true,
}

// Record 一条 proxyServer 录制（只取本工具要用的字段）。
type Record struct {
	Method         string              `json:"method"`
	URI            string              `json:"uri"`
	ClientStatus   int                 `json:"clientStatus"`
	UpstreamStatus int                 `json:"upstreamStatus"`
	Group          string              `json:"group"`
	ReqHeaders     map[string][]string `json:"reqHeaders"`
	ReqBodyB64     string              `json:"reqBodyB64"`
	RespHeaders    map[string][]string `json:"respHeaders"`
	RespBodyB64    string              `json:"respBodyB64"`
}

// b64Text base64 → 文本（空 / 非法 → 空串）。
//
// 非法 base64 不报错而是给空串：录制是**尽力而为**的附属产物，一条坏记录
// 不该让整批生成失败（Python 版同一口径）。
func b64Text(s string) string {
	if s == "" {
		return ""
	}
	b, err := base64.StdEncoding.DecodeString(s)
	if err != nil {
		return ""
	}
	return string(b)
}

// pathAndQuery 拆分 uri 为 path + query 参数（保留重复键）。
func pathAndQuery(uri string) (string, map[string][]string) {
	q := ""
	if i := strings.IndexByte(uri, '?'); i >= 0 {
		q = uri[i+1:]
		uri = uri[:i]
	}
	query := map[string][]string{}
	if q == "" {
		return uri, query
	}
	for _, kv := range strings.Split(q, "&") {
		if kv == "" {
			continue
		}
		k, v := kv, ""
		if i := strings.IndexByte(kv, '='); i >= 0 {
			k, v = kv[:i], kv[i+1:]
		}
		query[k] = append(query[k], v)
	}
	return uri, query
}

// reqIndex 请求侧「值 → ${...}」表（query / header / body 字段）。
//
// setdefault 语义：**同一个值只在首次出现处记一次**——避免一个常见值
// （如 "json"）被后面的字段抢占，也让结果稳定（不随遍历顺序变）。
func reqIndex(rec Record) map[string]string {
	m := map[string]string{}
	_, query := pathAndQuery(rec.URI)
	for k, vs := range query {
		for _, v := range vs {
			if v != "" {
				if _, dup := m[v]; !dup {
					m[v] = "${query." + k + "}"
				}
			}
		}
	}
	for k, vs := range rec.ReqHeaders {
		for _, v := range vs {
			if v != "" {
				if _, dup := m[v]; !dup {
					m[v] = "${header." + k + "}"
				}
			}
		}
	}
	body := b64Text(rec.ReqBodyB64)
	if body != "" {
		if node, err := DecodeOrdered([]byte(body)); err == nil {
			walkIndex(node, "body", m)
		}
	}
	return m
}

// walkIndex 递归把请求体里的字符串值记进索引（点路径：body.a.b、body.l.0）。
func walkIndex(node any, prefix string, m map[string]string) {
	switch v := node.(type) {
	case Ordered:
		for _, k := range v.Keys {
			walkIndex(v.Vals[k], prefix+"."+k, m)
		}
	case []any:
		for i, e := range v {
			walkIndex(e, fmt.Sprintf("%s.%d", prefix, i), m)
		}
	case string:
		if v != "" {
			if _, dup := m[v]; !dup {
				m[v] = "${" + prefix + "}"
			}
		}
	}
}

// Generate 一条录制 → 声明式交易节点 + 一条注（需手改/丢失的点）。
func Generate(rec Record) (Node, string) {
	method := strings.ToUpper(strings.TrimSpace(rec.Method))
	if method == "" {
		method = "GET"
	}
	path, _ := pathAndQuery(rec.URI)

	status := rec.ClientStatus
	if status == 0 {
		status = rec.UpstreamStatus
	}
	if status == 0 {
		status = 200 // 都没记（纯观测未转发）时按 200 兜底
	}

	index := reqIndex(rec)

	// 响应体：JSON → json:（可做回显替换）；否则 text:
	var respKeys []string
	var respVals []Node
	respKeys = append(respKeys, "status")
	respVals = append(respVals, Scalar(fmt.Sprintf("%d", status)))

	bodyText := b64Text(rec.RespBodyB64)
	if bodyText != "" {
		// JSON → json:（可做回显替换）；否则 text:
		// 用保序解析，让键序与录制一致（见 DecodeOrdered）。
		if parsed, err := DecodeOrdered([]byte(bodyText)); err == nil {
			respKeys = append(respKeys, "json")
			respVals = append(respVals, template(parsed, index))
		} else {
			// 非 JSON 体：原样 text:，但整段匹配请求值时仍替换
			// （Python 的 `index.get(node, node)` 语义——**未命中要回落原串**，
			//  不是给空串。我第一版直接 `index[bodyText]`，未命中就变 ""，
			//  实测把一段明文响应体清成了空——比不替换糟得多）。
			if repl, ok := index[bodyText]; ok {
				respVals = append(respVals, Str(repl))
			} else {
				respVals = append(respVals, Str(bodyText))
			}
			respKeys = append(respKeys, "text")
		}
	}

	// 响应头**照抄字面、不做回显替换**——头是元数据（Content-Type / Date / Set-Cookie…），
	// 把它替换成请求头的值会让「客户端一改请求头、挡板响应头跟着变」。
	// Python 版实测踩过：响应头 Content-Type 与请求头同值 → 被误写成 ${header.Content-Type}。
	var hdrKeys []string
	var hdrVals []Node
	var multi []string
	if len(rec.RespHeaders) > 0 {
		for _, k := range orderedHeaderKeys(rec.RespHeaders) {
			vs := rec.RespHeaders[k]
			if RESERVED[strings.ToLower(k)] || len(vs) == 0 {
				continue
			}
			hdrKeys = append(hdrKeys, k)
			hdrVals = append(hdrVals, Str(vs[0]))
			if len(vs) > 1 {
				multi = append(multi, fmt.Sprintf("%s（%d 值）", k, len(vs)))
			}
		}
	}
	if len(hdrKeys) > 0 {
		respKeys = append(respKeys, "headers")
		respVals = append(respVals, Map(hdrKeys, hdrVals))
	}

	tx := Map([]string{"method", "path", "response"},
		[]Node{Str(method), Str(pathOrSlash(path)), Map(respKeys, respVals)})

	var notes []string
	if !strings.Contains(path, "{") {
		notes = append(notes, "路径参数名需手改成 ${path.<名>} 并同步 path 写 {名}")
	}
	if len(multi) > 0 {
		notes = append(notes, "多值响应头仅取了首个值（声明式 headers 为单值）："+strings.Join(multi, "、"))
	}
	return tx, strings.Join(notes, "；")
}

func pathOrSlash(p string) string {
	if p == "" {
		return "/"
	}
	return p
}

// template 把响应里与请求同值的字符串改写成 ${...}（递归）。
func template(node any, index map[string]string) Node {
	switch v := node.(type) {
	case Ordered:
		vals := make([]Node, 0, len(v.Keys))
		for _, k := range v.Keys {
			vals = append(vals, template(v.Vals[k], index))
		}
		return Map(v.Keys, vals)
	case []any:
		items := make([]Node, 0, len(v))
		for _, e := range v {
			items = append(items, template(e, index))
		}
		return List(items)
	case string:
		if repl, ok := index[v]; ok {
			return Str(repl)
		}
		return Str(v)
	default:
		return Scalar(scalarText(node))
	}
}

// scalarText 数字/布尔/null 的 YAML 字面量。
func scalarText(node any) string {
	switch v := node.(type) {
	case nil:
		return "null"
	case bool:
		if v {
			return "true"
		}
		return "false"
	case json.Number:
		// UseNumber 原样保留：1.0 不被归一成 1（回放时要与录制一致）
		return v.String()
	case float64:
		if v == float64(int64(v)) {
			return fmt.Sprintf("%d", int64(v))
		}
		return fmt.Sprintf("%v", v)
	default:
		return fmt.Sprintf("%v", v)
	}
}

// sortedKeys 取映射键并**排序**。
//
// 用排序而非遍历顺序：Go 的 map 遍历本就随机，而输出是一份要入库/比对的 yaml——
// 随机序会让"同一份录制两次生成不同文件"。Python 那边是 parse 后保持原序，
// 但我们的回显替换只按**值**匹配（不按键序），故排序不影响正确性、只影响可复现。

// orderedHeaderKeys 响应头的键序。
//
// Record.ReqHeaders/RespHeaders 由 encoding/json 解成 map（顺序已丢），
// 而这里只有 map 可依。为保序需要另存一份原文键序——但那要改 Record 的
// 解析方式。**取舍**：响应头是元数据、通常 2~4 个，排序的代价可接受；
// 且与 Python 的差异只在多值头场景的**展示顺序**，不影响生成的正确性
// （头是照抄的，值不参与回显替换）。故这里用排序求确定输出。
func orderedHeaderKeys(m map[string][]string) []string {
	keys := make([]string, 0, len(m))
	for k := range m {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	return keys
}

package gendecl

import (
	"bytes"
	"encoding/json"
	"fmt"
	"io"
)

// Ordered 是一个**保序**的 JSON 对象。
//
// 为什么不能用 map[string]any：Go 的 map 遍历顺序随机，而本工具要生成一份
// **给人读、要与录制比对**的 yaml——同一份录制两次生成不同键序，复盘时对不上。
// Python 的 `json.loads` 保序、`safe_dump(sort_keys=False)` 也不再排，
// 故这边必须显式保序才对得齐。
type Ordered struct {
	Keys []string
	Vals map[string]any
}

// DecodeOrdered 解析 JSON 并保留对象键序（递归）。
func DecodeOrdered(data []byte) (any, error) {
	dec := json.NewDecoder(bytes.NewReader(data))
	dec.UseNumber() // 数字原样保留（1.0 不被归一成 1）
	v, err := readValue(dec)
	if err != nil {
		return nil, err
	}
	// 末尾必须只剩空白（容忍尾部换行）
	if _, err := dec.Token(); err != io.EOF {
		return nil, fmt.Errorf("JSON 末尾有多余内容")
	}
	return v, nil
}

func readValue(dec *json.Decoder) (any, error) {
	tok, err := dec.Token()
	if err != nil {
		return nil, err
	}
	return valueFrom(dec, tok)
}

func valueFrom(dec *json.Decoder, tok json.Token) (any, error) {
	switch v := tok.(type) {
	case json.Delim:
		switch v {
		case '{':
			return readObject(dec)
		case '[':
			return readArray(dec)
		default:
			return nil, fmt.Errorf("意外的定界符 %v", v)
		}
	case json.Number:
		return v, nil // json.Number 是 string 别名，保留原文
	case string:
		return v, nil
	case bool:
		return v, nil
	case nil:
		return nil, nil
	default:
		return nil, fmt.Errorf("不支持的 JSON 值 %T", tok)
	}
}

func readObject(dec *json.Decoder) (Ordered, error) {
	obj := Ordered{Vals: map[string]any{}}
	for dec.More() {
		keyTok, err := dec.Token()
		if err != nil {
			return obj, err
		}
		key, ok := keyTok.(string)
		if !ok {
			return obj, fmt.Errorf("对象键不是字符串: %v", keyTok)
		}
		val, err := readValue(dec)
		if err != nil {
			return obj, err
		}
		if _, dup := obj.Vals[key]; !dup {
			obj.Keys = append(obj.Keys, key)
		}
		obj.Vals[key] = val
	}
	// 吃掉结束的 '}'
	if _, err := dec.Token(); err != nil {
		return obj, err
	}
	return obj, nil
}

func readArray(dec *json.Decoder) ([]any, error) {
	var arr []any
	for dec.More() {
		v, err := readValue(dec)
		if err != nil {
			return nil, err
		}
		arr = append(arr, v)
	}
	// 吃掉结束的 ']'
	if _, err := dec.Token(); err != nil {
		return nil, err
	}
	return arr, nil
}

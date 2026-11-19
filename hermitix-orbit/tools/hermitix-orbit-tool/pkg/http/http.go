// Package http 提供冒烟用的直连 HTTP 客户端。
//
// 为什么不用默认 Transport：本机系统代理（如 Privoxy）会拦截 127.0.0.1 请求，
// 导致探活超时、冒烟假失败。这里显式禁用代理，与本机 Python 冒烟脚本同口径。
package http

import (
	"bytes"
	"encoding/json"
	"io"
	"mime/multipart"
	"net/http"
	"time"
)

// Response 是一次请求的结果。Body 是原始字节，RawBody 便于断言字符串片段。
type Response struct {
	StatusCode int
	Header     http.Header
	Body       []byte
	RawBody    string
}

// Client 是直连 HTTP 客户端。
type Client struct {
	inner http.Client
}

// NewClient 建立禁用代理的客户端。
func NewClient(timeout time.Duration) *Client {
	return &Client{inner: http.Client{
		Timeout:   timeout,
		Transport: &http.Transport{Proxy: nil}, // 直连，不走系统代理
	}}
}

// NewNoRedirectClient 建立**不跟随重定向**的客户端（SSO 授权端点返回 302
// 跳外部 IdP，跟随就拿不到状态码与 Location）。把 3xx 当普通响应返回。
func NewNoRedirectClient(timeout time.Duration) *Client {
	return &Client{inner: http.Client{
		Timeout:   timeout,
		Transport: &http.Transport{Proxy: nil},
		CheckRedirect: func(*http.Request, []*http.Request) error {
			return http.ErrUseLastResponse
		},
	}}
}

// Location 取响应的 Location 头（重定向目标）。
func (r Response) Location() string {
	if r.Header == nil {
		return ""
	}
	return r.Header.Get("Location")
}

// Do 发一次 JSON 请求（body 为 nil 表示无请求体）。
func (c *Client) Do(method, url string, body map[string]any, headers map[string]string) (Response, error) {
	var reader *bytes.Reader
	if body != nil {
		payload, err := json.Marshal(body)
		if err != nil {
			return Response{}, err
		}
		reader = bytes.NewReader(payload)
	}

	var req *http.Request
	var err error
	if reader == nil {
		req, err = http.NewRequest(method, url, nil)
	} else {
		req, err = http.NewRequest(method, url, reader)
	}
	if err != nil {
		return Response{}, err
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Accept", "application/json")
	for k, v := range headers {
		req.Header.Set(k, v)
	}

	resp, err := c.inner.Do(req)
	if err != nil {
		return Response{}, err
	}
	defer func() { _ = resp.Body.Close() }()

	payload, err := io.ReadAll(resp.Body)
	if err != nil {
		return Response{}, err
	}
	return Response{
		StatusCode: resp.StatusCode,
		Header:     resp.Header,
		Body:       payload,
		RawBody:    string(payload),
	}, nil
}

// Get 发 GET 请求。
func (c *Client) Get(url string, headers map[string]string) (Response, error) {
	return c.Do("GET", url, nil, headers)
}

// PostJSON 发 POST 请求（JSON 体）。
func (c *Client) PostJSON(url string, body map[string]any, headers map[string]string) (Response, error) {
	return c.Do("POST", url, body, headers)
}

// PutJSON 发 PUT 请求（JSON 体）。
func (c *Client) PutJSON(url string, body map[string]any, headers map[string]string) (Response, error) {
	return c.Do("PUT", url, body, headers)
}

// PatchJSON 发 PATCH 请求（JSON 体）。
func (c *Client) PatchJSON(url string, body map[string]any, headers map[string]string) (Response, error) {
	return c.Do("PATCH", url, body, headers)
}

// Delete 发 DELETE 请求。
func (c *Client) Delete(url string, headers map[string]string) (Response, error) {
	return c.Do("DELETE", url, nil, headers)
}

// GetRaw 发 GET 请求并只返回状态码与原始文本（用于非 JSON 响应，如 Prometheus 指标）。
func (c *Client) GetRaw(url string, headers map[string]string) (int, string, error) {
	resp, err := c.Get(url, headers)
	if err != nil {
		return 0, "", err
	}
	return resp.StatusCode, resp.RawBody, nil
}

// UploadMultipart 以 multipart/form-data 上传文件（制品/附件等）。
// fields 是普通文本字段，filename/content 是文件部分。
func (c *Client) UploadMultipart(url, filename string, content []byte, fields map[string]string,
	headers map[string]string) (Response, error) {
	body := &bytes.Buffer{}
	writer := multipart.NewWriter(body)
	for k, v := range fields {
		if err := writer.WriteField(k, v); err != nil {
			return Response{}, err
		}
	}
	part, err := writer.CreateFormFile("file", filename)
	if err != nil {
		return Response{}, err
	}
	if _, err := part.Write(content); err != nil {
		return Response{}, err
	}
	if err := writer.Close(); err != nil {
		return Response{}, err
	}

	req, err := http.NewRequest("POST", url, body)
	if err != nil {
		return Response{}, err
	}
	req.Header.Set("Content-Type", writer.FormDataContentType())
	req.Header.Set("Accept", "application/json")
	for k, v := range headers {
		req.Header.Set(k, v)
	}

	resp, err := c.inner.Do(req)
	if err != nil {
		return Response{}, err
	}
	defer func() { _ = resp.Body.Close() }()
	payload, err := io.ReadAll(resp.Body)
	if err != nil {
		return Response{}, err
	}
	return Response{
		StatusCode: resp.StatusCode,
		Header:     resp.Header,
		Body:       payload,
		RawBody:    string(payload),
	}, nil
}

// DecodeEnvelope 解析统一信封 {code, message, data}。
func DecodeEnvelope(r Response) (map[string]any, error) {
	var envelope map[string]any
	if err := json.Unmarshal(r.Body, &envelope); err != nil {
		return nil, err
	}
	return envelope, nil
}

// EnvelopeCode 取出业务码（解析失败返回 -1）。
func EnvelopeCode(r Response) int {
	envelope, err := DecodeEnvelope(r)
	if err != nil {
		return -1
	}
	if code, ok := envelope["code"].(float64); ok {
		return int(code)
	}
	return -1
}

// Data 取出信封里的 data 字段（data 为对象时）。
func Data(r Response) map[string]any {
	return EnvelopeData(r)
}

// EnvelopeData 取出信封里的 data 字段。
//
// 兼容两种形态：data 是对象（常见）时原样返回；**data 是数组**时
// 装进 {"list": [...]} 返回——因为脚本上下文（ScriptContext）会把它
// 塞进 map，调用方按同一个键取即可，不必各自判断类型。
func EnvelopeData(r Response) map[string]any {
	envelope, err := DecodeEnvelope(r)
	if err != nil {
		return map[string]any{}
	}
	switch data := envelope["data"].(type) {
	case map[string]any:
		return data
	case []any:
		return map[string]any{"list": data}
	default:
		return map[string]any{}
	}
}

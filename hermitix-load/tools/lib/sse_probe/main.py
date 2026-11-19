"""SSE 探针:订阅引擎实时流,把帧写到文件(测试用)。"""
import sys
import urllib.request

url = sys.argv[1]
out = sys.argv[2]
deadline = __import__("time").time() + int(sys.argv[3]) if len(sys.argv) > 3 else None

req = urllib.request.Request(url, headers={"Accept": "text/event-stream"})
with urllib.request.urlopen(req, timeout=30) as r, open(out, "wb") as f:
    import time
    while deadline is None or time.time() < deadline:
        chunk = r.read1(4096)
        if not chunk:
            break
        f.write(chunk)
        f.flush()

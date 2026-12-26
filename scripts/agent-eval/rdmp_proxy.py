#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
RDMP 记录型反向代理：监听 18084，转发到 8084，并把每次请求的操作落盘成 JSONL。

用途：agent 的工具调用（查询/创建/审批/驳回）最终都表现为对 RDMP 的 HTTP 调用，
代理在中间如实记录，从而在不改被测代码的前提下还原出「本轮调用了哪些工具」。

启动：
  python rdmp_proxy.py --listen 18084 --upstream http://localhost:8084 --log rdmp-ops.log
"""

import argparse
import http.client
import json
import os
import socket
import threading
import time
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

STATE = {"log": "rdmp-ops.log", "upstream": "http://localhost:8084"}
LOCK = threading.Lock()

SKIP_HEADERS = ("host", "content-length", "connection", "accept-encoding",
                 "transfer-encoding", "keep-alive", "proxy-connection", "upgrade")


def upstream_call(method, path, body, headers):
    """向 RDMP 发起请求。

    关键点：必须关闭上游 socket 的 Nagle。http.client 会分两次写（先头后体），
    在 Windows 上不开 TCP_NODELAY 会稳定多出约 2s（实测 GET 30ms / POST 2s→超时），
    足以打满 agent 侧的 RDMP 读超时。
    """
    parsed = urllib.parse.urlparse(STATE["upstream"])
    port = parsed.port or (443 if parsed.scheme == "https" else 80)
    if parsed.scheme == "https":
        conn = http.client.HTTPSConnection(parsed.hostname, port, timeout=30)
    else:
        conn = http.client.HTTPConnection(parsed.hostname, port, timeout=30)
    conn.connect()
    try:
        conn.sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
    except OSError:
        pass
    out = {}
    for k, v in headers.items():
        if k.lower() in SKIP_HEADERS:
            continue
        out[k] = v
    out["Content-Length"] = str(len(body or b""))
    out["Connection"] = "close"
    conn.request(method, path, body=body or None, headers=out)
    resp = conn.getresponse()
    data = resp.read()
    hdrs = dict(resp.getheaders())
    status = resp.status
    conn.close()
    return status, hdrs, data


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    # 关掉 Nagle：否则「响应头」与「响应体」分两次写出会触发延迟 ACK，实测多出约 2s，
    # 足以把 agent 侧的 RDMP 读超时（默认 3s）打满，导致大批用例假性降级。
    disable_nagle_algorithm = True
    wbufsize = 0

    def _record(self, body_text, up_ms=0):
        with LOCK:
            with open(STATE["log"], "a", encoding="utf-8") as f:
                f.write(json.dumps({
                    "ts": time.time(),
                    "method": self.command,
                    "path": self.path,
                    "body": body_text[:4000],
                    "up_ms": up_ms,
                }, ensure_ascii=False) + "\n")

    def _read_body(self):
        """读请求体：兼容 Content-Length 与 chunked 两种传输。

        Java 的 HttpClient/RestClient 对未知长度的请求体使用 chunked，
        若只按 Content-Length 读会拿到空体，上游表现为「Required request body is missing」。
        """
        te = (self.headers.get("Transfer-Encoding") or "").lower()
        if "chunked" in te:
            data = b""
            while True:
                line = self.rfile.readline()
                if not line:
                    break
                line = line.strip()
                if not line:
                    continue
                try:
                    size = int(line.split(b";")[0], 16)
                except ValueError:
                    break
                if size == 0:
                    while True:
                        trailer = self.rfile.readline()
                        if trailer in (b"\r\n", b"\n", b""):
                            break
                    break
                data += self.rfile.read(size)
                self.rfile.read(2)
            return data
        length = int(self.headers.get("Content-Length") or 0)
        return self.rfile.read(length) if length else b""

    def _proxy(self):
        body = self._read_body()
        t0 = time.time()
        try:
            status, hdrs, data = upstream_call(self.command, self.path, body, dict(self.headers))
        except Exception as exc:  # 上游不可达
            data = json.dumps({"code": 502, "message": str(exc)}, ensure_ascii=False).encode("utf-8")
            status = 502
            hdrs = {"Content-Type": "application/json;charset=UTF-8"}
        up_ms = int((time.time() - t0) * 1000)
        self._record(body.decode("utf-8", "replace"), up_ms)
        # 状态行 + 响应头 + 响应体一次性写出，避免分片写入触发延迟 ACK。
        reason = self.responses.get(status, ("OK",))[0] if status in self.responses else "OK"
        head = ["HTTP/1.1 %d %s" % (status, reason)]
        for k, v in hdrs.items():
            if k.lower() in ("transfer-encoding", "connection", "content-length"):
                continue
            head.append("%s: %s" % (k, v))
        head.append("Content-Length: %d" % len(data))
        payload = ("\r\n".join(head) + "\r\n\r\n").encode("latin-1", "replace") + data
        try:
            self.wfile.write(payload)
        except Exception:
            pass

    do_GET = do_POST = do_PUT = do_DELETE = do_PATCH = _proxy

    def log_message(self, *args):
        pass


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--listen", type=int, default=18084)
    ap.add_argument("--upstream", default="http://localhost:8084")
    ap.add_argument("--log", default=os.path.join(os.path.dirname(os.path.abspath(__file__)), "rdmp-ops.log"))
    args = ap.parse_args()
    STATE["log"] = args.log
    STATE["upstream"] = args.upstream
    open(args.log, "a", encoding="utf-8").close()
    srv = ThreadingHTTPServer(("127.0.0.1", args.listen), Handler)
    srv.daemon_threads = True
    print("rdmp proxy: 127.0.0.1:%d -> %s (log=%s)" % (args.listen, args.upstream, args.log), flush=True)
    srv.serve_forever()


if __name__ == "__main__":
    main()

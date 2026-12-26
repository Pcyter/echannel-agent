#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
OpenAI 兼容适配器：把 agent-eval 的 openai 接入方式接到 echannel-agent 的对话接口。

  POST /v1/chat/completions
      body: {"model": ..., "messages": [{"role": "user", "content": "<case_key> :: <任务描述>"}]}
      resp: OpenAI 形状 {"choices":[{"message":{"role":"assistant","content": ..., "tool_calls":[...]}}]}

case_key 用于从 registry.json 取回该用例的真实配置：
  turns        多轮输入（缺省用 prompt 全文作为单轮）
  allowedTools 本轮授权的写工具（模拟前端勾选）
  user         X-User-Id
  setup        前置动作（直连 RDMP 建夹具并捕获变量，如 REQ_CODE）

工具轨迹来源：rdmp_proxy.py 记录的 RDMP 调用日志，按窗口增量换算为 agent 工具名。

启动：
  python agent_openai_shim.py --port 18000 --registry <registry.json> --ops-log <rdmp-ops.log>
"""

import argparse
import json
import os
import threading
import urllib.error
import urllib.parse
import urllib.request
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

CFG = {
    "agent_base": "http://localhost:8081",
    "rdmp_base": "http://localhost:8084",
    "registry": "registry.json",
    "ops_log": "rdmp-ops.log",
    "timeout": 300,
}
LOCK = threading.Lock()


# --------------------------------------------------------------------------- #
def load_registry():
    with open(CFG["registry"], "r", encoding="utf-8") as f:
        return json.load(f)


def log_size():
    try:
        return os.path.getsize(CFG["ops_log"])
    except OSError:
        return 0


def read_ops_since(offset):
    try:
        with open(CFG["ops_log"], "r", encoding="utf-8") as f:
            f.seek(offset)
            lines = f.read().splitlines()
    except OSError:
        return []
    ops = []
    for ln in lines:
        ln = ln.strip()
        if not ln:
            continue
        try:
            ops.append(json.loads(ln))
        except ValueError:
            pass
    return ops


def ops_to_tools(ops):
    """把 RDMP 调用换算成 agent 工具名（与 runtime 的四个对话工具对应）。"""
    tools = []
    for op in ops:
        method = op.get("method", "").upper()
        path = op.get("path", "")
        base = path.split("?")[0].rstrip("/")
        body = {}
        try:
            body = json.loads(op.get("body") or "{}")
        except ValueError:
            body = {}
        if method == "GET" and base == "/api/v1/requirements":
            params = {}
            if "?" in path:
                for kv in path.split("?", 1)[1].split("&"):
                    if "=" in kv:
                        k, v = kv.split("=", 1)
                        params[k] = urllib.parse.unquote(v)
            tools.append({"name": "rdmp_requirement_query", "input": params})
        elif method == "POST" and base == "/api/v1/requirements":
            tools.append({"name": "rdmp_requirement_create", "input": body})
        elif method == "POST" and base.endswith("/transitions"):
            action = str(body.get("action") or "")
            if action == "approve":
                name = "rdmp_requirement_approve"
            elif action == "reject":
                name = "rdmp_requirement_reject"
            else:
                name = "rdmp_requirement_transition"
            tools.append({"name": name, "input": body})
    return tools


# --------------------------------------------------------------------------- #
def http_json(url, payload, headers=None, method="POST", timeout=None):
    data = json.dumps(payload, ensure_ascii=False).encode("utf-8") if payload is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Content-Type", "application/json")
    for k, v in (headers or {}).items():
        req.add_header(k, v)
    try:
        with urllib.request.urlopen(req, timeout=timeout or CFG["timeout"]) as r:
            text = r.read().decode("utf-8", "replace")
            return r.status, (json.loads(text) if text.strip() else None), text
    except urllib.error.HTTPError as e:
        text = e.read().decode("utf-8", "replace")
        try:
            parsed = json.loads(text)
        except ValueError:
            parsed = None
        return e.code, parsed, text
    except Exception as exc:
        return 0, None, "%s: %s" % (type(exc).__name__, exc)


def subst(text, vars_map):
    if isinstance(text, str):
        out = text
        for k, v in (vars_map or {}).items():
            out = out.replace("{%s}" % k, str(v))
        return out
    if isinstance(text, dict):
        return dict((k, subst(v, vars_map)) for k, v in text.items())
    if isinstance(text, list):
        return [subst(v, vars_map) for v in text]
    return text


def run_setup(steps, vars_map):
    for st in steps or []:
        path = subst(st["path"], vars_map)
        url = (CFG["rdmp_base"].rstrip("/") + path) if path.startswith("/") else path
        body = subst(st.get("body"), vars_map) if st.get("body") is not None else None
        status, parsed, text = http_json(url, body, headers=st.get("headers"), method=st.get("method", "POST"))
        if status >= 400:
            raise RuntimeError("前置动作失败 %s %s -> %s %s" % (st.get("method"), path, status, text[:200]))
        for var, jpath in (st.get("capture") or {}).items():
            cur = parsed
            for tok in jpath.lstrip("$.").split("."):
                if isinstance(cur, dict) and tok in cur:
                    cur = cur[tok]
                else:
                    cur = None
                    break
            if cur is not None:
                vars_map[var] = cur


def chat_turn(session_id, text, allowed_tools, user, task_id=None):
    url = CFG["agent_base"].rstrip("/") + "/api/v1/chat"
    payload = {"sessionId": session_id, "input": text, "allowedTools": allowed_tools or []}
    headers = {"X-User-Id": user}
    if task_id:
        headers["X-Task-Id"] = task_id
    return http_json(url, payload, headers=headers)


# --------------------------------------------------------------------------- #
class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def _send(self, obj, status=200):
        data = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json;charset=UTF-8")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_POST(self):
        if not self.path.rstrip("/").endswith("/chat/completions"):
            self._send({"error": {"message": "unsupported path %s" % self.path}}, 404)
            return
        length = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(length).decode("utf-8", "replace") if length else "{}"
        try:
            body = json.loads(raw)
        except ValueError:
            body = {}
        prompt = ""
        for m in body.get("messages") or []:
            if m.get("role") == "user":
                prompt = m.get("content") or ""
                break

        key, _, desc = prompt.partition(" :: ")
        registry = load_registry()
        spec = (registry.get("cases") or {}).get(key.strip())
        if spec is None:
            spec = {"turns": [prompt.strip()], "allowedTools": registry.get("defaultAllowedTools", []),
                    "user": registry.get("defaultUser", "eval-bot")}

        vars_map = {}
        offset = log_size()
        try:
            run_setup(spec.get("setup"), vars_map)
        except Exception as exc:
            self._send({"error": {"message": "setup failed: %s" % exc}}, 500)
            return

        turns = [subst(t, vars_map) for t in (spec.get("turns") or [desc or prompt])]
        allowed = spec.get("allowedTools") or []
        user = spec.get("user") or registry.get("defaultUser", "eval-bot")
        session = spec.get("session") or ("eval-" + key.strip().replace("/", "-"))
        task_id = spec.get("taskId")

        replies = []
        error = ""
        with LOCK:
            for idx, t in enumerate(turns):
                tid = task_id if (task_id and idx == 0) else None
                status, parsed, text = chat_turn(session, t, allowed, user, tid)
                if status >= 400 or parsed is None:
                    error = "chat turn %d http=%s %s" % (idx + 1, status, text[:300])
                    break
                data = parsed.get("data") or {}
                replies.append({
                    "turn": idx + 1,
                    "input": t,
                    "text": data.get("text") or "",
                    "status": data.get("status"),
                    "degraded": data.get("degraded"),
                    "degradeReason": data.get("degradeReason"),
                    "steps": data.get("steps") or [],
                    "clarification": data.get("clarification"),
                })
        ops = read_ops_since(offset)
        tools = ops_to_tools(ops)

        content = "\n".join("【第%d轮】%s" % (r["turn"], r["text"]) for r in replies)
        if error:
            content = (content + "\n" + error).strip()
        tool_calls = []
        for i, t in enumerate(tools):
            tool_calls.append({
                "id": "call_%d_%s" % (i, uuid.uuid4().hex[:6]),
                "type": "function",
                "function": {"name": t["name"], "arguments": json.dumps(t["input"], ensure_ascii=False)},
            })
        payload = {
            "id": "chatcmpl-" + uuid.uuid4().hex,
            "object": "chat.completion",
            "model": body.get("model") or "echannel-agent",
            "choices": [{
                "index": 0,
                "finish_reason": "stop",
                "message": {"role": "assistant", "content": content, "tool_calls": tool_calls},
            }],
            "echannel_meta": {
                "case_key": key.strip(),
                "turns": replies,
                "error": error,
                "raw_ops": ops,
            },
        }
        self._send(payload)

    def do_GET(self):
        if self.path.rstrip("/").endswith("/models"):
            self._send({"object": "list", "data": [{"id": "echannel-agent", "object": "model"}]})
            return
        self._send({"error": {"message": "unsupported"}}, 404)

    def log_message(self, *args):
        pass


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=18000)
    ap.add_argument("--agent-base", default="http://localhost:8081")
    ap.add_argument("--rdmp-base", default="http://localhost:8084")
    ap.add_argument("--registry", default=os.path.join(os.path.dirname(os.path.abspath(__file__)), "registry.json"))
    ap.add_argument("--ops-log", default=os.path.join(os.path.dirname(os.path.abspath(__file__)), "rdmp-ops.log"))
    ap.add_argument("--timeout", type=int, default=300)
    args = ap.parse_args()
    CFG.update({
        "agent_base": args.agent_base,
        "rdmp_base": args.rdmp_base,
        "registry": args.registry,
        "ops_log": args.ops_log,
        "timeout": args.timeout,
    })
    srv = ThreadingHTTPServer(("127.0.0.1", args.port), Handler)
    srv.daemon_threads = True
    print("agent shim: 127.0.0.1:%d/v1/chat/completions -> %s" % (args.port, args.agent_base), flush=True)
    srv.serve_forever()


if __name__ == "__main__":
    main()

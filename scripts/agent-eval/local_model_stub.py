"""本地确定性模型桩（Anthropic Messages 协议），仅用于外部模型通道不可用时的集成回归。

它按 AgentScopeModelAdapter 约定的单对象 JSON 协议输出：
- 需要创建需求时输出 {"tool":"rdmp_requirement_create","arguments":{"title":...}}；
- 其余输出 {"tool":null,"answer":...}，把意图编排、槽位隔离、幂等查重与纠正话术
  全部留给被测系统自身处理。

启动：python scripts/agent-eval/local_model_stub.py --port 9009
配套 app 启动：export NEWLAND_BASE_URL=http://localhost:9009（spring.profiles.active=newland）
"""

import argparse
import json
import re
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

CREATE_WORDS = ("新增需求", "加一条需求", "创建需求", "新建需求", "再建一次", "标题是")
TITLE_PATTERNS = (
    r"(?:新增需求|加一条需求|创建需求|新建需求)[：:]\s*([^\s，。！？]+)",
    r"标题是\s*([^\s，。！？]+)",
)


def extract_title(text):
    for pattern in TITLE_PATTERNS:
        m = re.search(pattern, text or "")
        if m:
            return m.group(1).strip()
    return None


def decide(messages):
    user_texts = [m.get("content", "") for m in messages if m.get("role") == "user"]
    last = user_texts[-1] if user_texts else ""
    if any(word in last for word in CREATE_WORDS):
        title = extract_title(last)
        if title is None and ("再建一次" in last or "还是刚才那条" in last):
            for prior in reversed(user_texts[:-1]):
                title = extract_title(prior)
                if title:
                    break
        if title:
            return {"tool": "rdmp_requirement_create",
                    "arguments": {"title": title}, "reason": "按用户要求创建需求"}
        return {"tool": None, "answer": "请补充需求标题，我才能继续创建。"}
    if "审批通过" in last or "审批驳回" in last or "驳回" in last:
        # 上游不可达时（D-07）由 RdmpClient 抛出「需求平台暂时不可用」；正常轮次由编排层接管
        return {"tool": "rdmp_requirement_approve", "arguments": {"id": 1},
                "reason": "按用户要求处理审批"}
    return {"tool": None, "answer": "已收到，我将按当前上下文处理。"}


class Handler(BaseHTTPRequestHandler):
    def log_message(self, fmt, *args):
        pass

    def do_POST(self):
        length = int(self.headers.get("Content-Length", "0"))
        body = json.loads(self.rfile.read(length).decode("utf-8") or "{}")
        messages = body.get("messages", [])
        out = decide(messages)
        print("[%s] user=%s -> %s" % (time.strftime("%H:%M:%S"),
              (messages[-1].get("content", "") if messages else "")[:80],
              json.dumps(out, ensure_ascii=False)), flush=True)
        response = {
            "id": "msg-stub",
            "type": "message",
            "role": "assistant",
            "model": "local-stub",
            "content": [{"type": "text", "text": json.dumps(out, ensure_ascii=False)}],
            "stop_reason": "end_turn",
            "usage": {"input_tokens": 10, "output_tokens": 20},
        }
        data = json.dumps(response, ensure_ascii=False).encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=9009)
    args = ap.parse_args()
    server = ThreadingHTTPServer(("127.0.0.1", args.port), Handler)
    print("local model stub listening on 127.0.0.1:%d" % args.port, flush=True)
    server.serve_forever()


if __name__ == "__main__":
    main()

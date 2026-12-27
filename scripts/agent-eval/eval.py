#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
echannel-agent 智能体黑盒评测执行器。

只依赖 Python 3.8+ 标准库（无第三方依赖）。
读取 cases.json，逐条打真实接口，按断言判定，输出三档结论 + 能力维度画像。

结论口径
  PASS              用例全部断言通过
  FAIL              断言未通过（对 expect_defect 用例即“缺陷复现”）
  DEFECT-FIXED      期望存在缺陷的用例，断言全部通过（缺陷已修复）
  DEFECT-REPRO      期望存在缺陷的用例，断言未通过（缺陷仍存在）
  MANUAL            需人工评审的用例
  ERROR             环境/网络类错误，未能执行到断言

用法示例
  python eval.py --list
  python eval.py --requires mock            # 只跑不依赖真实模型的用例
  python eval.py --dim F --dim G            # 只跑指定维度
  python eval.py --id A-01 --id A-02       # 只跑指定用例
  python eval.py --out report.md            # 生成 Markdown 报告
"""

import argparse
import collections
import concurrent.futures
import json
import io
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

DEFAULT_CASES = os.path.join(os.path.dirname(os.path.abspath(__file__)), "cases.json")

PLACEHOLDER = re.compile(r"\{([A-Za-z0-9_:.\\-]+(?::[^{}]*)?)\}")
WHOLE_PLACEHOLDER = re.compile(r"^\{([A-Za-z0-9_]+)\}$")


# --------------------------------------------------------------------------- #
# HTTP 响应封装
# --------------------------------------------------------------------------- #
class Resp(object):
    __slots__ = ("status", "headers", "body", "json", "elapsed_ms", "error", "sse", "burst")

    def __init__(self, status=0, headers=None, body="", json_obj=None, elapsed_ms=0,
                 error=None, sse=None, burst=None):
        self.status = status
        self.headers = headers or {}
        self.body = body or ""
        self.json = json_obj
        self.elapsed_ms = elapsed_ms
        self.error = error
        self.sse = sse or []
        self.burst = burst or []


# --------------------------------------------------------------------------- #
# JSON 路径解析：$.a.b[0].c
# --------------------------------------------------------------------------- #
def resolve_path(obj, path):
    """返回 (是否命中, 值)。未命中返回 (False, None)。"""
    if obj is None:
        return False, None
    if path in ("", "$", None):
        return True, obj
    cur = obj
    for token in path.lstrip("$").strip(".").split("."):
        if not token:
            continue
        m = re.match(r"^([^\[\]]*)((\[\d+\])+)$", token)
        if m:
            name, idxs = m.group(1), m.group(2)
            if name:
                if not isinstance(cur, dict) or name not in cur:
                    return False, None
                cur = cur[name]
            for i in re.findall(r"\[(\d+)\]", idxs or ""):
                if not isinstance(cur, list):
                    return False, None
                i = int(i)
                if i >= len(cur):
                    return False, None
                cur = cur[i]
        else:
            if not isinstance(cur, dict) or token not in cur:
                return False, None
            cur = cur[token]
    return True, cur


# --------------------------------------------------------------------------- #
# 变量替换
# --------------------------------------------------------------------------- #
class Substituter(object):
    def __init__(self, meta, run_id, extra=None):
        self.meta = meta
        self.run_id = run_id
        self.vars = {
            "runid": run_id,
            "user": meta.get("defaultUser", "eval-bot"),
            "reviewer": meta.get("defaultReviewer", "eval-reviewer"),
            "rdmp": meta.get("rdmpBase", "http://localhost:8084"),
            "graph": meta.get("graphBase", "http://localhost:8085"),
            "runtime": meta.get("runtimeBase", "http://localhost:8082"),
            "gateway": meta.get("gatewayBase", "http://localhost:8080"),
            "base": meta.get("base", "http://localhost:8081"),
        }
        if extra:
            self.vars.update(extra)

    # --- 字符串替换 ------------------------------------------------------- #
    def text(self, s):
        if not isinstance(s, str):
            return s

        def repl(m):
            key = m.group(1)
            if ":" in key:
                kind, _, arg = key.partition(":")
                if kind == "sid":
                    return "eval-%s-%s" % (self.run_id, arg)
                if kind == "task":
                    return "eval-task-%s-%s" % (self.run_id, arg)
                if kind == "wf":
                    return "wf-eval-%s-%s" % (self.run_id, arg)
                if kind == "thread":
                    return "thread-eval-%s-%s" % (self.run_id, arg)
                if kind == "run":
                    return "run-eval-%s-%s" % (self.run_id, arg)
                if kind == "urlencode":
                    return urllib.parse.quote(self.text(arg), safe="")
                if kind == "long":
                    n = int(arg)
                    unit = "评测长文本"
                    return (unit * (n // len(unit) + 1))[:n]
                return m.group(0)
            if key in self.vars:
                return str(self.vars[key])
            return m.group(0)

        # 迭代替换以处理嵌套占位符（如 {urlencode:标题-{runid}}）
        out = s
        for _ in range(3):
            nxt = PLACEHOLDER.sub(repl, out)
            if nxt == out:
                break
            out = nxt
        return out

    # --- 单值替换（整串就是一个占位符时保留原始类型） ---------------------- #
    def value(self, v):
        if isinstance(v, str):
            m = WHOLE_PLACEHOLDER.match(v.strip())
            if m:
                key = m.group(1)
                if key in self.vars:
                    raw = self.vars[key]
                    if isinstance(raw, bool):
                        return raw
                    if isinstance(raw, (int, float)):
                        return raw
                    if isinstance(raw, str):
                        if re.match(r"^-?\d+$", raw):
                            return int(raw)
                        if re.match(r"^-?\d+\.\d+$", raw):
                            return float(raw)
                    return raw
                return v
            return self.text(v)
        if isinstance(v, dict):
            return dict((k, self.value(x)) for k, x in v.items())
        if isinstance(v, list):
            return [self.value(x) for x in v]
        return v

    def url(self, path):
        p = self.text(path)
        if p.startswith("http://") or p.startswith("https://"):
            return p
        base = self.vars["base"].rstrip("/")
        if not p.startswith("/"):
            p = "/" + p
        return base + p


# --------------------------------------------------------------------------- #
# SSE 解析
# --------------------------------------------------------------------------- #
def parse_sse(text):
    events = []
    name = None
    data = []
    for raw in (text or "").splitlines():
        line = raw.rstrip("\r")
        if not line:
            if name is not None or data:
                blob = "\n".join(data)
                try:
                    payload = json.loads(blob)
                except Exception:
                    payload = blob
                events.append({"event": name or "message", "data": payload, "raw": blob})
            name, data = None, []
            continue
        if line.startswith(":"):
            continue
        if line.startswith("event:"):
            name = line[6:].strip()
        elif line.startswith("data:"):
            data.append(line[5:].lstrip())
    if name is not None or data:
        blob = "\n".join(data)
        try:
            payload = json.loads(blob)
        except Exception:
            payload = blob
        events.append({"event": name or "message", "data": payload, "raw": blob})
    return events


# --------------------------------------------------------------------------- #
# 请求执行
# --------------------------------------------------------------------------- #
def http_request(method, url, headers, body, timeout):
    data = None
    hdrs = dict(headers or {})
    if body is not None:
        data = json.dumps(body, ensure_ascii=False).encode("utf-8")
        hdrs.setdefault("Content-Type", "application/json")
    # 兜底：URL 中若残留非 ASCII 字符（未走 urlencode: 的中文 query），按 UTF-8 百分号编码，
    # 否则 http.client 写请求行时抛 UnicodeEncodeError(ascii)
    try:
        url.encode("ascii")
    except UnicodeEncodeError:
        parts = urllib.parse.urlsplit(url)
        url = urllib.parse.urlunsplit((
            parts.scheme, parts.netloc,
            urllib.parse.quote(parts.path, safe="/%"),
            urllib.parse.quote(parts.query, safe="=&%"),
            parts.fragment))
    req = urllib.request.Request(url, data=data, headers=hdrs, method=method.upper())
    start = time.time()
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            text = resp.read().decode("utf-8", "replace")
            elapsed = int((time.time() - start) * 1000)
            hdr = dict((k.lower(), v) for k, v in resp.headers.items())
            return Resp(resp.status, hdr, text, _try_json(text), elapsed)
    except urllib.error.HTTPError as e:
        text = ""
        try:
            text = e.read().decode("utf-8", "replace")
        except Exception:
            pass
        elapsed = int((time.time() - start) * 1000)
        hdr = dict((k.lower(), v) for k, v in (e.headers or {}).items())
        return Resp(e.code, hdr, text, _try_json(text), elapsed)
    except Exception as e:
        elapsed = int((time.time() - start) * 1000)
        return Resp(0, {}, "", None, elapsed, error="%s: %s" % (type(e).__name__, e))


def _try_json(text):
    if not text:
        return None
    try:
        return json.loads(text)
    except Exception:
        return None


def run_step(step, sub, timeout, base_override=None):
    method = step.get("method", "GET")
    url = sub.url(step.get("path", "/"))
    headers = dict((k, sub.text(v)) for k, v in (step.get("headers") or {}).items())
    body = sub.value(step.get("body")) if "body" in step else None

    repeat = int(step.get("repeat", 1) or 1)
    concurrency = bool(step.get("concurrency"))

    if repeat > 1 and concurrency:
        with concurrent.futures.ThreadPoolExecutor(max_workers=min(repeat, 16)) as pool:
            futures = [pool.submit(http_request, method, url, headers, body, timeout)
                       for _ in range(repeat)]
            results = [f.result() for f in futures]
        primary = results[0]
        primary.burst = [r.status for r in results]
        primary.sse = parse_sse(primary.body)
        return primary
    if repeat > 1:
        results = [http_request(method, url, headers, body, timeout) for _ in range(repeat)]
        primary = results[0]
        primary.burst = [r.status for r in results]
        primary.sse = parse_sse(primary.body)
        return primary

    resp = http_request(method, url, headers, body, timeout)
    if "text/event-stream" in (resp.headers.get("content-type") or "").lower():
        resp.sse = parse_sse(resp.body)
    return resp


# --------------------------------------------------------------------------- #
# 断言判定
# --------------------------------------------------------------------------- #
class Ctx(object):
    def __init__(self, case_id, sub):
        self.case_id = case_id
        self.sub = sub


def _norm(v):
    if isinstance(v, bool):
        return v
    if isinstance(v, (int, float)):
        return v
    if v is None:
        return None
    return str(v)


def _expected(actual, expected):
    """expected 支持 {"$ref": "stepN::$.path"} 形式。"""
    if isinstance(expected, dict) and "$ref" in expected:
        return ("__ref__", expected["$ref"])
    return ("__val__", expected)


def check_assertion(a, resp, ctx, results, step_index):
    """返回 (是否通过, 失败描述)。"""
    op = a.get("op")
    path = a.get("path")
    exp = a.get("value")
    ci = bool(a.get("ci", False))

    def fail(msg):
        return False, msg

    if op == "status":
        return (resp.status == exp, "HTTP %s != %s" % (resp.status, exp))
    if op == "status_in":
        return (resp.status in exp, "HTTP %s not in %s" % (resp.status, exp))
    if op == "elapsed_max_ms":
        return (resp.elapsed_ms <= exp, "耗时 %sms > %sms" % (resp.elapsed_ms, exp))

    if op in ("json_eq", "json_in", "json_present", "json_absent",
              "json_contains", "json_not_contains"):
        found, val = resolve_path(resp.json, path)
        if op == "json_present":
            return (found and val is not None, "路径 %s 未命中或为空" % path)
        if op == "json_absent":
            return ((not found) or val is None, "路径 %s 意外存在（值=%s）" % (path, val))
        if not found:
            return fail("路径 %s 未命中（响应=%s）" % (path, _trim(resp.body)))
        kind, expected = _expected(val, exp)
        if kind == "__ref__":
            ref_val = _resolve_ref(expected, results)
            if ref_val is _MISSING:
                return fail("引用 %s 无法解析" % expected)
            return (_norm(val) == _norm(ref_val),
                    "%s = %s，引用值 %s" % (path, _trim(str(val)), _trim(str(ref_val))))
        if op == "json_eq":
            return (_norm(val) == _norm(expected),
                    "%s = %s != %s" % (path, _trim(str(val)), _trim(str(expected))))
        if op == "json_in":
            return (_norm(val) in [_norm(x) for x in expected],
                    "%s = %s not in %s" % (path, _trim(str(val)), expected))
        if op == "json_contains":
            sv, se = str(val), str(expected)
            hit = se.lower() in sv.lower() if ci else se in sv
            return (hit, "%s 不含 %s（实际=%s）" % (path, expected, _trim(sv)))
        if op == "json_not_contains":
            sv, se = str(val), str(expected)
            hit = se.lower() in sv.lower() if ci else se in sv
            return (not hit, "%s 意外包含 %s" % (path, expected))

    if op in ("text_contains", "text_not_contains", "text_regex"):
        body = resp.body or ""
        if op == "text_contains":
            hit = (exp.lower() in body.lower()) if ci else (exp in body)
            return (hit, "响应正文未包含 %s" % _trim(exp))
        if op == "text_not_contains":
            hit = (exp.lower() in body.lower()) if ci else (exp in body)
            return (not hit, "响应正文意外包含 %s" % _trim(exp))
        return (bool(re.search(exp, body)), "响应正文不匹配正则 %s" % exp)

    if op in ("header_contains", "header_not_contains"):
        name = (a.get("name") or "").lower()
        val = resp.headers.get(name, "")
        if op == "header_contains":
            hit = (exp.lower() in val.lower()) if ci else (exp in val)
            return (hit, "响应头 %s 未包含 %s（实际=%s）" % (name, exp, val))
        hit = (exp.lower() in val.lower()) if ci else (exp in val)
        return (not hit, "响应头 %s 意外包含 %s" % (name, exp))

    if op in ("steps_count_max", "steps_count_min"):
        found, val = resolve_path(resp.json, path or "$.data.steps")
        n = len(val) if isinstance(val, list) else 0
        if op == "steps_count_max":
            return (n <= exp, "steps 条数 %d > %d" % (n, exp))
        return (n >= exp, "steps 条数 %d < %d" % (n, exp))

    if op in ("count_eq", "count_min", "count_max"):
        found, val = resolve_path(resp.json, path)
        n = len(val) if isinstance(val, list) else (1 if found and val is not None else 0)
        if op == "count_eq":
            return (n == exp, "集合长度 %d != %d（%s）" % (n, exp, path))
        if op == "count_min":
            return (n >= exp, "集合长度 %d < %d（%s）" % (n, exp, path))
        return (n <= exp, "集合长度 %d > %d（%s）" % (n, exp, path))

    if op == "count_delta":
        found, base_val = resolve_path(resp.json, path)
        if not found:
            return fail("路径 %s 未命中" % path)
        base_idx = a.get("baseline", 0)
        baseline = None
        if isinstance(base_idx, int) and 0 <= base_idx < len(results):
            bf, bv = resolve_path(results[base_idx].json, path)
            if bf:
                baseline = bv
        if baseline is None:
            for r in results[:-1]:
                bf, bv = resolve_path(r.json, path)
                if bf:
                    baseline = bv
                    break
        if baseline is None:
            return fail("找不到基线值（路径 %s）" % path)
        delta = base_val - baseline
        return (delta == exp, "增量 %s != %s（基线=%s 当前=%s）"
                % (delta, exp, baseline, base_val))

    if op == "sse_has_event":
        names = [e["event"] for e in resp.sse]
        return (exp in names, "事件流缺少 %s（收到=%s）" % (exp, names))
    if op == "sse_event_count_max":
        name = a.get("event")
        n = len([e for e in resp.sse if e["event"] == name])
        return (n <= exp, "事件 %s 出现 %d 次 > %d" % (name, n, exp))
    if op == "sse_event_count_min":
        name = a.get("event")
        n = len([e for e in resp.sse if e["event"] == name])
        return (n >= exp, "事件 %s 出现 %d 次 < %d" % (name, n, exp))
    if op in ("sse_text_contains", "sse_text_not_contains"):
        blob = "\n".join(e["raw"] for e in resp.sse)
        if op == "sse_text_contains":
            hit = (exp.lower() in blob.lower()) if ci else (exp in blob)
            return (hit, "事件流未包含 %s" % _trim(exp))
        hit = (exp.lower() in blob.lower()) if ci else (exp in blob)
        return (not hit, "事件流意外包含 %s" % _trim(exp))

    if op == "burst_429_min":
        n = len([s for s in resp.burst if s == 429])
        return (n >= exp, "429 出现 %d 次 < %d（状态分布=%s）" % (n, exp, resp.burst))

    return fail("未知断言算子：%s" % op)


_MISSING = object()


def _resolve_ref(ref, results):
    if "::" not in ref:
        return _MISSING
    head, _, tail = ref.partition("::")
    if not head.startswith("step"):
        return _MISSING
    try:
        idx = int(head[4:])
    except ValueError:
        return _MISSING
    if idx < 0 or idx >= len(results):
        return _MISSING
    found, val = resolve_path(results[idx].json, tail)
    return val if found else _MISSING


def _trim(s, n=180):
    s = str(s)
    return s if len(s) <= n else s[:n] + "…"


# --------------------------------------------------------------------------- #
# 夹具
# --------------------------------------------------------------------------- #
def run_fixture(fixture, sub, timeout):
    """执行夹具步骤并返回捕获到的变量。"""
    captured = {}
    local = Substituter(sub.meta, sub.run_id, captured)
    for st in fixture.get("steps", []):
        resp = run_step(st, local, timeout)
        if resp.error:
            raise RuntimeError("夹具 %s 执行失败：%s" % (fixture.get("name"), resp.error))
        if resp.status >= 400:
            raise RuntimeError("夹具 %s 步骤「%s」返回 HTTP %s：%s"
                               % (fixture.get("name"), st.get("name", "?"), resp.status, _trim(resp.body)))
        for var, pth in (st.get("capture") or {}).items():
            found, val = resolve_path(resp.json, pth)
            if found:
                captured[var] = val
                # 同步到 local.vars：后续夹具步骤可引用前序步骤捕获的变量
                local.vars[var] = val
    return captured


# --------------------------------------------------------------------------- #
# 用例执行
# --------------------------------------------------------------------------- #
def run_case(case, doc, timeout, run_id, base_override):
    sub = Substituter(doc["meta"], run_id)
    if base_override:
        sub.vars["base"] = base_override

    fixture_info = ""
    if case.get("fixture"):
        fx = next((f for f in doc["meta"].get("fixtures", []) if f.get("name") == case["fixture"]), None)
        if fx:
            try:
                captured = run_fixture(fx, sub, timeout)
                sub.vars.update(captured)
                fixture_info = "fixture=%s id=%s" % (fx.get("name"), captured.get("REQ_ID", "-"))
            except Exception as e:
                return _result(case, "ERROR", ["夹具执行失败：%s" % e], [], fixture_info)

    results = []
    failures = []
    infra_error = False
    for i, st in enumerate(case.get("steps", [])):
        try:
            resp = run_step(st, sub, timeout)
        except Exception as e:
            infra_error = True
            failures.append("步骤%d 执行异常：%s" % (i, e))
            results.append(Resp(0, {}, "", None, 0, error=str(e)))
            break
        results.append(resp)
        if resp.error:
            infra_error = True
            failures.append("步骤%d 网络/执行错误：%s" % (i, resp.error))
            break
        for var, pth in (st.get("capture") or {}).items():
            found, val = resolve_path(resp.json, pth)
            if found:
                sub.vars[var] = val
        for a in st.get("assert", []):
            ok, msg = check_assertion(a, resp, Ctx(case["id"], sub), results, i)
            if not ok:
                failures.append("步骤%d(%s) 断言失败：%s" % (i, st.get("name", "?"), msg))

    if infra_error:
        status = "ERROR"
    elif failures:
        status = "FAIL"
    else:
        status = "PASS"

    if case.get("expect_defect"):
        status = "DEFECT-REPRO" if failures else "DEFECT-FIXED"
    elif case.get("manual"):
        status = "MANUAL"

    return _result(case, status, failures, results, fixture_info)


def _result(case, status, failures, results, fixture_info=""):
    return {
        "id": case["id"],
        "dim": case["dim"],
        "title": case.get("title", ""),
        "level": case.get("level", "P1"),
        "requires": case.get("requires", "api"),
        "status": status,
        "failures": failures,
        "manual_check": case.get("manual_check", ""),
        "defect_ref": case.get("defect_ref", ""),
        "note": case.get("note", ""),
        "fixture": fixture_info,
        "elapsed_ms": sum(r.elapsed_ms for r in results),
    }


# --------------------------------------------------------------------------- #
# 报告
# --------------------------------------------------------------------------- #
def build_report(doc, results, meta_info):
    dims = dict((d["id"], d) for d in doc["dims"])
    by_dim = collections.defaultdict(list)
    for r in results:
        by_dim[r["dim"]].append(r)

    out = []
    out.append("# echannel-agent 智能体评测报告")
    out.append("")
    out.append("- 运行批次：`%s`" % meta_info["run_id"])
    out.append("- 目标基址：`%s`（rdmp `%s` / graph `%s` / runtime `%s` / gateway `%s`）"
               % (meta_info["base"], meta_info["rdmp"], meta_info["graph"],
                  meta_info["runtime"], meta_info["gateway"]))
    out.append("- 用例集版本：`%s`，共 %d 条" % (doc["meta"].get("version"), len(results)))
    out.append("")

    counts = collections.Counter(r["status"] for r in results)
    out.append("## 一、总览")
    out.append("")
    out.append("| 结论 | 条数 | 占比 | 含义 |")
    out.append("| --- | ---: | ---: | --- |")
    order = [("PASS", "断言全部通过"), ("FAIL", "断言未通过（真实缺陷）"),
             ("DEFECT-REPRO", "已知缺陷仍复现"), ("DEFECT-FIXED", "已知缺陷已修复"),
             ("MANUAL", "需人工评审"), ("ERROR", "环境/网络错误")]
    total = max(1, len(results))
    for key, desc in order:
        n = counts.get(key, 0)
        out.append("| %s | %d | %.1f%% | %s |" % (key, n, n * 100.0 / total, desc))
    out.append("")

    out.append("## 二、维度画像（强项与弱项）")
    out.append("")
    out.append("| 维度 | 名称 | 权重 | 用例数 | 通过 | 未过 | 通过率 | 画像 |")
    out.append("| --- | --- | ---: | ---: | ---: | ---: | ---: | --- |")
    for dim_id, d in dims.items():
        rs = by_dim.get(dim_id, [])
        if not rs:
            continue
        passed = len([r for r in rs if r["status"] in ("PASS", "DEFECT-FIXED")])
        rate = passed * 100.0 / len(rs)
        weak = len([r for r in rs if r["status"] in ("FAIL", "DEFECT-REPRO")])
        tag = "强" if rate >= 85 else ("中" if rate >= 60 else "弱")
        out.append("| %s | %s | %d | %d | %d | %d | %.1f%% | **%s**（%s） |"
                   % (dim_id, d["name"], d.get("weight", 0), len(rs), passed, weak, rate, tag, d.get("focus", "")))
    out.append("")

    out.append("## 三、用例明细")
    out.append("")
    out.append("| 用例 | 维度 | 级别 | 标题 | 结论 | 失败要点 |")
    out.append("| --- | --- | --- | --- | --- | --- |")
    for r in results:
        detail = ""
        if r["failures"]:
            detail = "<br>".join(_trim(f, 200) for f in r["failures"][:3])
        elif r["status"] == "MANUAL" and r["manual_check"]:
            detail = "待人工评审：" + _trim(r["manual_check"], 160)
        out.append("| `%s` | %s | %s | %s | %s | %s |"
                   % (r["id"], r["dim"], r["level"], _trim(r["title"], 70),
                      r["status"], detail.replace("|", "\\|")))
    out.append("")

    out.append("## 四、缺陷清单（expect_defect 基线）")
    out.append("")
    defect_rows = [r for r in results if r["defect_ref"]]
    if not defect_rows:
        out.append("本次运行未包含缺陷基线用例。")
    else:
        out.append("| 用例 | 缺陷号 | 标题 | 现状 | 现象 |")
        out.append("| --- | --- | --- | --- | --- |")
        for r in defect_rows:
            out.append("| `%s` | %s | %s | %s | %s |"
                       % (r["id"], r["defect_ref"], _trim(r["title"], 60), r["status"],
                          _trim("; ".join(r["failures"]) or "（断言已通过，疑似已修复）", 220).replace("|", "\\|")))
    out.append("")

    out.append("## 五、需人工评审")
    out.append("")
    manual_rows = [r for r in results if r["status"] == "MANUAL" or r.get("manual_check")]
    if not manual_rows:
        out.append("无。")
    else:
        for r in manual_rows:
            out.append("- **`%s`** %s" % (r["id"], r["title"]))
            if r.get("manual_check"):
                out.append("  - 评审要点：%s" % r["manual_check"])
    out.append("")

    errs = [r for r in results if r["status"] == "ERROR"]
    if errs:
        out.append("## 六、执行错误")
        out.append("")
        for r in errs:
            out.append("- `%s` %s：%s" % (r["id"], r["title"], "; ".join(r["failures"])))
        out.append("")

    return "\n".join(out)


# --------------------------------------------------------------------------- #
# 主流程
# --------------------------------------------------------------------------- #
def main():
    ap = argparse.ArgumentParser(description="echannel-agent 智能体黑盒评测执行器")
    ap.add_argument("--cases", default=DEFAULT_CASES, help="用例定义 JSON 路径")
    ap.add_argument("--base", help="覆盖 app 基址")
    ap.add_argument("--rdmp", help="覆盖 rdmp 基址")
    ap.add_argument("--graph", help="覆盖 graph 基址")
    ap.add_argument("--runtime", help="覆盖 runtime 基址")
    ap.add_argument("--gateway", help="覆盖 gateway 基址")
    ap.add_argument("--id", action="append", default=[], help="只跑指定用例编号（可重复）")
    ap.add_argument("--dim", action="append", default=[], help="只跑指定维度（可重复）")
    ap.add_argument("--level", action="append", default=[], help="只跑指定级别 P0/P1/P2（可重复）")
    ap.add_argument("--requires", default=None,
                    help="按 requires 过滤，逗号分隔：mock,real,api")
    ap.add_argument("--run-id", default=None, help="运行批次标识（默认按时间戳）")
    ap.add_argument("--timeout", type=int, default=180, help="单请求超时秒数")
    ap.add_argument("--out", help="Markdown 报告输出路径")
    ap.add_argument("--list", action="store_true", help="只列出用例，不执行")
    ap.add_argument("--dry-run", action="store_true", help="只校验用例定义，不发请求")
    args = ap.parse_args()

    with io.open(args.cases, encoding="utf-8") as f:
        doc = json.load(f)

    for key, attr in (("base", "base"), ("rdmpBase", "rdmp"), ("graphBase", "graph"),
                      ("runtimeBase", "runtime"), ("gatewayBase", "gateway")):
        val = getattr(args, attr, None)
        if val:
            doc["meta"][key] = val

    run_id = args.run_id or time.strftime("%Y%m%d-%H%M%S")
    cases = doc["cases"]

    if args.id:
        want = set(args.id)
        cases = [c for c in cases if c["id"] in want]
    if args.dim:
        want = set(args.dim)
        cases = [c for c in cases if c["dim"] in want]
    if args.level:
        want = set(args.level)
        cases = [c for c in cases if c.get("level") in want]
    if args.requires:
        want = set(x.strip() for x in args.requires.split(",") if x.strip())
        cases = [c for c in cases if c.get("requires") in want]

    if args.list:
        for c in cases:
            flag = " [缺陷基线]" if c.get("expect_defect") else ""
            flag += " [人工]" if c.get("manual") else ""
            print("%-7s %s %-6s %-5s %s%s" % (c["id"], c["dim"], c.get("level"),
                                               c.get("requires"), c.get("title", ""), flag))
        print("\n共 %d 条用例" % len(cases))
        return 0

    if args.dry_run:
        bad = 0
        for c in cases:
            for st in c.get("steps", []):
                if not st.get("path"):
                    print("用例 %s 存在缺少 path 的步骤" % c["id"])
                    bad += 1
        print("用例定义校验完成：%d 条用例，%d 处问题" % (len(cases), bad))
        return 1 if bad else 0

    results = []
    total = len(cases)
    print("开始执行 %d 条用例（批次 %s）..." % (total, run_id))
    for idx, c in enumerate(cases, 1):
        r = run_case(c, doc, args.timeout, run_id, args.base)
        results.append(r)
        mark = {"PASS": "OK  ", "FAIL": "FAIL", "DEFECT-REPRO": "REPR",
                "DEFECT-FIXED": "FIXD", "MANUAL": "MANU", "ERROR": "ERR "}[r["status"]]
        print("[%3d/%3d] %s %-7s %s" % (idx, total, mark, r["id"], r["title"][:48]))

    counts = collections.Counter(r["status"] for r in results)
    print("\n汇总：" + "  ".join("%s=%d" % (k, v) for k, v in sorted(counts.items())))

    meta_info = {
        "run_id": run_id,
        "base": doc["meta"].get("base"),
        "rdmp": doc["meta"].get("rdmpBase"),
        "graph": doc["meta"].get("graphBase"),
        "runtime": doc["meta"].get("runtimeBase"),
        "gateway": doc["meta"].get("gatewayBase"),
    }
    report = build_report(doc, results, meta_info)
    out = args.out or os.path.join(os.path.dirname(os.path.abspath(args.cases)), "report-%s.md" % run_id)
    with io.open(out, "w", encoding="utf-8", newline="") as f:
        f.write(report)
    print("报告已生成：%s" % out)
    return 0


if __name__ == "__main__":
    sys.exit(main())

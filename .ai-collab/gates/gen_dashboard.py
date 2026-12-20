#!/usr/bin/env python3
"""看板生成器：从任务卡与 trace.json 生成 dashboard.html（协作结果可视化）。

用法: python .ai-collab/gates/gen_dashboard.py
退出码: 0=生成成功且数据完整  1=生成成功但有"数据异常/未声明"块  2=致命错误（不覆盖旧看板）

防御约定见 .ai-collab/failures/playbook.md「看板生成失败模式」节：
  - 每个提取块独立容错，异常块在卡片上显示"数据异常+原因"，其余正常渲染
  - 无法判定的状态显示"未声明"（灰），宁可未知不误判
  - trace.json 支持可选 final_review: passed/pending/rejected
  - 头部强制显示生成时间与数据来源
  - 只用语义色变量，零字面色
产物可读性约定（2026-12-07 补）：
  - 预览面板以静态服务打开单文件，外部相对链接必然不可达 →
    产物全文内嵌，本地 file:// 打开时链接兜底
  - 产物 markdown 不裸奔：内置轻量渲染器转 HTML（标题/表格/列表/代码/粗体），
    先整体 HTML 转义再做 markdown 变换，防注入
"""
import datetime
import html
import json
import re
import subprocess
import sys
from pathlib import Path

PROJECT_ROOT = Path(__file__).resolve().parents[2]
TASKS_DIR = PROJECT_ROOT / ".ai-collab" / "tasks"
PROJECT_CFG = PROJECT_ROOT / ".ai-collab" / "project.json"


def project_name():
    """项目名取 .ai-collab/project.json，缺省不硬编码任何项目。"""
    try:
        return json.loads(PROJECT_CFG.read_text(encoding="utf-8")).get("name", "当前项目")
    except (OSError, json.JSONDecodeError):
        return "当前项目"
DASHBOARD_PATH = PROJECT_ROOT / ".ai-collab" / "dashboard.html"
IMAGE_SUFFIXES = {".png", ".jpg", ".jpeg", ".webp"}
GATES_DIR = Path(__file__).resolve().parent

STATUS_ENUM = ["待契约评审", "实现中", "验收中", "已放行", "已打回"]
FINAL_REVIEW_ENUM = {"passed": "通过", "pending": "待审", "rejected": "打回"}
ROLE_STATUS_MAP = {"完成": "完成", "进行中": "进行中", "待授标": "待授标", "打回": "打回"}
GATES = [("开工准入", "check_ready.py"), ("契约完整性", "check_contract.py"),
         ("路径白名单", "check_paths.py"), ("四联追溯", "check_trace.py")]
STAGES = ["Opus 契约", "Sol 实现", "Terra 验收", "Luna 取证", "Opus 终审"]
ARTIFACT_FIELDS = [("任务卡", "task_card"), ("架构决策 ADR", "adr"),
                   ("接口契约", "api_contract"), ("验收标准", "acceptance"),
                   ("测试报告", "test_report")]


class Block:
    """独立容错的提取块：出错时记录原因，不拖垮整个卡片。"""

    def __init__(self, label):
        self.label = label
        self.error = None
        self.value = None

    def run(self, fn):
        try:
            self.value = fn()
        except Exception as exc:  # noqa: BLE001 —— 按约定，异常块显式上报
            self.error = f"{type(exc).__name__}: {exc}"
        return self

    @property
    def ok(self):
        return self.error is None


def esc(text):
    return html.escape(str(text), quote=True)


# ---------------- 轻量 markdown 渲染（零依赖） ----------------

def _md_inline(text):
    """行内变换：代码、粗体、斜体。输入已 HTML 转义。"""
    text = re.sub(r"`([^`]+)`", r"<code>\1</code>", text)
    text = re.sub(r"\*\*([^*]+)\*\*", r"<strong>\1</strong>", text)
    text = re.sub(r"(?<!\*)\*([^*\s][^*]*?)\*(?!\*)", r"<em>\1</em>", text)
    return text


def md_to_html(src):
    """极简 markdown → HTML：标题/表格/代码块/列表/引用/分隔线/段落。
    先整体转义防注入，再按行解析。不支持嵌套复杂结构（产物文档够用）。"""
    lines = html.escape(src).splitlines()
    out = []
    i, n = 0, len(lines)
    while i < n:
        line = lines[i]
        stripped = line.strip()
        if not stripped:
            i += 1
            continue
        # 代码块
        if stripped.startswith("```"):
            body = []
            i += 1
            while i < n and not lines[i].strip().startswith("```"):
                body.append(lines[i])
                i += 1
            i += 1  # 跳过收尾 ```
            out.append("<pre class='md-code'>" + "\n".join(body) + "</pre>")
            continue
        # 标题
        m = re.match(r"^(#{1,4})\s+(.*)$", stripped)
        if m:
            level = min(len(m.group(1)) + 1, 5)  # 产物标题从 h2 起，给页面标题留位
            out.append(f"<h{level} class='md-h'>{_md_inline(m.group(2))}</h{level}>")
            i += 1
            continue
        # 分隔线
        if re.match(r"^-{3,}$", stripped):
            out.append("<hr class='md-hr'>")
            i += 1
            continue
        # 表格
        if stripped.startswith("|") and i + 1 < n and re.match(r"^\|[\s:|-]+\|?$", lines[i + 1].strip()):
            rows = []
            while i < n and lines[i].strip().startswith("|"):
                rows.append(lines[i].strip())
                i += 1
            header = [c.strip() for c in rows[0].strip("|").split("|")]
            body_rows = [[c.strip() for c in r.strip("|").split("|")] for r in rows[2:]]
            thead = "".join(f"<th>{_md_inline(c)}</th>" for c in header)
            tbody = "".join(
                "<tr>" + "".join(f"<td>{_md_inline(c)}</td>" for c in row) + "</tr>"
                for row in body_rows
            )
            out.append(f"<table class='md-table'><thead><tr>{thead}</tr></thead><tbody>{tbody}</tbody></table>")
            continue
        # 引用
        if stripped.startswith("&gt;") or stripped.startswith(">"):
            body = [stripped.lstrip("&gt;").lstrip(">")]
            i += 1
            while i < n and lines[i].strip().startswith((">", "&gt;")):
                body.append(lines[i].strip().lstrip("&gt;").lstrip(">"))
                i += 1
            out.append("<blockquote class='md-quote'>" + _md_inline(" ".join(body)) + "</blockquote>")
            continue
        # 无序列表
        if re.match(r"^[-*]\s+", stripped):
            items = []
            while i < n and re.match(r"^[-*]\s+", lines[i].strip()):
                items.append(_md_inline(re.sub(r"^[-*]\s+", "", lines[i].strip())))
                i += 1
            out.append("<ul class='md-ul'>" + "".join(f"<li>{x}</li>" for x in items) + "</ul>")
            continue
        # 有序列表
        if re.match(r"^\d+\.\s+", stripped):
            items = []
            while i < n and re.match(r"^\d+\.\s+", lines[i].strip()):
                items.append(_md_inline(re.sub(r"^\d+\.\s+", "", lines[i].strip())))
                i += 1
            out.append("<ol class='md-ol'>" + "".join(f"<li>{x}</li>" for x in items) + "</ol>")
            continue
        # 段落（连续非空非结构行）
        para = [stripped]
        i += 1
        while i < n and lines[i].strip() and not re.match(r"^(#{1,4}\s|[-*]\s|\d+\.\s|\||```|>)", lines[i].strip()):
            para.append(lines[i].strip())
            i += 1
        out.append("<p class='md-p'>" + _md_inline(" ".join(para)) + "</p>")
    return "\n".join(out)


# ---------------- 数据提取 ----------------

def normalize_status(raw):
    raw = (raw or "").strip()
    return raw if raw in STATUS_ENUM else "未声明"


def normalize_role_status(raw):
    first = re.split(r"[（(，,：:\s]", (raw or "").strip(), maxsplit=1)[0]
    return ROLE_STATUS_MAP.get(first, "未声明"), (raw or "").strip()


def parse_ts(raw):
    m = re.match(r"^\s*(\d{4})-(\d{2})-(\d{2})(?:\s+(\d{2}):(\d{2}))?", raw or "")
    if not m:
        return ("0000", "00", "00", "00", "00")
    y, mo, d, hh, mm = m.groups()
    return (y, mo, d, hh or "00", mm or "00")


def trace_file_ok(task_dir, rel):
    return bool(rel) and (task_dir / rel).exists()


def load_task(task_dir):
    """返回任务卡数据；内部各块独立容错。"""
    data = {"id": task_dir.name, "blocks": [], "stage_notes": [], "stage_whys": {}}

    def block(label, fn):
        b = Block(label).run(fn)
        data["blocks"].append(b)
        return b

    def read_trace():
        return json.loads((task_dir / "trace.json").read_text(encoding="utf-8"))

    def read_task_md():
        return (task_dir / "task.md").read_text(encoding="utf-8")

    trace_b = block("trace.json", read_trace)
    md_b = block("task.md", read_task_md)
    trace = trace_b.value if trace_b.ok else {}
    text = md_b.value if md_b.ok else ""

    def get_status():
        line = next(l for l in text.splitlines() if l.strip().startswith("| 状态"))
        raw = line.split("|")[2].strip()
        return raw, normalize_status(raw)

    status_b = block("状态", get_status) if text else None
    if status_b is None:
        status_b = Block("状态")
        status_b.error = "task.md 缺失，无法读取状态"
        data["blocks"].append(status_b)
    data["status_raw"] = status_b.value[0] if status_b.ok else None
    data["status"] = status_b.value[1] if status_b.ok else "未声明"

    def stages():
        s = {}
        notes = []
        whys = {}
        if not trace_b.ok:
            reason = f"trace.json 不可用（{trace_b.error}）—— 五阶段的完成依据全部无法判定，先修数据再看阶段。"
            data["stage_notes"] = notes
            data["stage_whys"] = {name: reason for name in STAGES}
            return {name: None for name in STAGES}
        # Opus 契约：四件套逐个点名，缺哪个直接说哪个
        contract_files = [("task_card", "任务卡 task.md"), ("adr", "架构决策 adr.md"),
                          ("api_contract", "接口契约 api-contract.md"), ("acceptance", "验收标准 acceptance.feature")]
        missing = [lbl for key, lbl in contract_files if not trace_file_ok(task_dir, trace.get(key, ""))]
        s["Opus 契约"] = not missing
        if missing:
            whys["Opus 契约"] = ("四件套缺 " + "、".join(missing)
                                 + "：trace.json 未声明路径，或文件不在该任务目录下。补齐后回填 trace.json 再重跑看板。")
        # Sol 实现 = 有实现报告 或 已提交代码（二者其一即为完成）；缺 commit 只降级为提示，不判未完成
        sol_report_ok = trace_file_ok(task_dir, trace.get("sol_report", ""))
        sol_done = sol_report_ok or bool(trace.get("commit"))
        s["Sol 实现"] = sol_done
        if sol_done and not trace.get("commit") and sol_report_ok:
            notes.append("Sol 实现已完成但 commit 为空（代码未提交）—— 提交后回填 trace.json，此项转绿")
        if not sol_done:
            whys["Sol 实现"] = ("sol-report.md 未找到，且 trace.json 的 commit 为空 —— 二者至少要有其一："
                                "提交代码后回填 commit，或补 sol-report.md。")
        # Terra 验收
        s["Terra 验收"] = trace_file_ok(task_dir, trace.get("test_report", ""))
        if not s["Terra 验收"]:
            whys["Terra 验收"] = ("test-report.md 未找到 —— Terra 需出具测试报告，"
                                  "并在 trace.json 的 test_report 字段声明文件名。")
        # Luna 取证 = PNG 截图 或 已声明 status 的文本/DOM 证据，二者取其一
        kinds = set()
        declared, existing = [], []
        for x in trace.get("screenshots", []):
            if not isinstance(x, dict) or not x.get("path"):
                continue
            declared.append(str(x["path"]))
            if not (task_dir / x["path"]).exists():
                continue
            existing.append(str(x["path"]))
            if Path(x["path"]).suffix.lower() in IMAGE_SUFFIXES:
                kinds.add("image")
            elif str(x.get("status", "")).upper() in ("WARN", "PASS", "OK"):
                kinds.add("text")
        s["Luna 取证"] = bool(kinds)
        if kinds == {"text"}:
            notes.append("Luna 仅有文本/DOM 证据（status=WARN），PNG 截图未落盘")
        if not s["Luna 取证"]:
            if not declared:
                whys["Luna 取证"] = ("trace.json 的 screenshots 为空 —— Luna 未产出任何证据（PNG 截图，"
                                     "或带 PASS/WARN/OK 状态的文本/DOM 证据）。")
            elif not existing:
                whys["Luna 取证"] = ("声明的证据文件在任务目录内均不存在：" + "、".join(declared)
                                     + " —— 把证据落到任务目录 screenshots/ 下，并回填正确路径。")
            else:
                whys["Luna 取证"] = ("证据文件存在但都不可用（非 PNG/JPG，且 status 不是 PASS/WARN/OK）："
                                     + "、".join(existing) + " —— 补 PNG 截图，或给文本证据声明合法 status。")
        fr = trace.get("final_review")
        s["Opus 终审"] = FINAL_REVIEW_ENUM.get(fr) if fr in FINAL_REVIEW_ENUM else None
        fr_note = (trace.get("final_review_note") or "").strip()
        if s["Opus 终审"] == "待审":
            whys["Opus 终审"] = fr_note or "final_review=pending —— 终审未给结论，请在 trace.json 补 final_review_note 写明遗留项。"
        elif s["Opus 终审"] == "打回":
            whys["Opus 终审"] = fr_note or "final_review=rejected —— 按打回意见返工后重新终审。"
        elif s["Opus 终审"] is None:
            whys["Opus 终审"] = "trace.json 未声明 final_review（passed/pending/rejected）—— 终审未开始或结果未回填。"
        data["stage_notes"] = notes
        data["stage_whys"] = whys
        return s

    data["stages"] = block("五阶段", stages).value

    def roles():
        out = []
        for m in re.finditer(r"^\| (Opus|Sol|Terra|Luna) \|(.+)\|$", text, re.M):
            cols = [c.strip() for c in m.group(2).split("|")]
            norm, raw = normalize_role_status(cols[-1] if cols else "")
            out.append({"role": m.group(1), "deliverable": cols[0] if cols else "", "status": norm, "raw": raw})
        return out

    data["roles"] = block("分工表", roles).value

    def decisions():
        rows = [l for l in text.splitlines() if re.match(r"^\|\s*20\d{2}-", l)]
        tagged = {"FAIL": 0, "WARN": 0}
        parsed = []
        for r in rows:
            for key in tagged:
                if f"{key}：" in r or f"{key}:" in r:
                    tagged[key] += 1
            parsed.append(parse_ts(r.split("|")[1] if "|" in r else r))
        parsed.sort()
        return {"total": len(rows), "fail": tagged["FAIL"], "warn": tagged["WARN"], "last": parsed[-1] if parsed else None}

    data["decisions"] = block("决策日志", decisions).value

    def paths():
        m = re.search(r"## allowed_paths.*?```\n(.*?)```", text, re.S)
        if not m:
            raise ValueError("未找到 allowed_paths 代码块")
        return len([l for l in m.group(1).splitlines() if l.strip()])

    data["paths"] = block("allowed_paths", paths).value

    def links():
        out = []
        if trace_b.ok:
            for label, field in ARTIFACT_FIELDS:
                rel = trace.get(field, "")
                if rel and trace_file_ok(task_dir, rel):
                    out.append((label, f"tasks/{task_dir.name}/{rel}"))
        return out

    data["links"] = block("产物链接", links).value

    def artifacts():
        out = []
        if trace_b.ok:
            for label, field in ARTIFACT_FIELDS:
                rel = trace.get(field, "")
                path = task_dir / rel if rel else None
                if path and path.exists():
                    atext = path.read_text(encoding="utf-8", errors="replace")
                    if len(atext) > 30000:
                        atext = atext[:30000] + "\n\n……（超 30KB，已截断，全文见原文件）"
                    out.append({"label": label, "rel": rel, "html": md_to_html(atext)})
        return out

    data["artifacts"] = block("产物内容", artifacts).value
    return data


def run_gates(task_id):
    """实跑四道门禁取真实红绿灯；返回 (results, had_error)。"""
    results, had_error = [], False
    for label, script in GATES:
        try:
            r = subprocess.run(
                [sys.executable, str(GATES_DIR / script), task_id],
                cwd=PROJECT_ROOT, capture_output=True, text=True, timeout=90,
            )
            out = (r.stdout or "") + (r.stderr or "")
            results.append({
                "label": label,
                "code": r.returncode,
                "warn": out.count("[WARN]"),
                "fail": out.count("[FAIL]"),
                "ok": out.count("[OK]"),
                "status": "PASS" if r.returncode == 0 else ("FAIL" if r.returncode == 1 else "ERR"),
            })
        except subprocess.TimeoutExpired:
            results.append({"label": label, "code": 2, "status": "ERR", "warn": 0, "fail": 0, "ok": 0})
            had_error = True
        except Exception as exc:  # noqa: BLE001
            results.append({"label": label, "code": 2, "status": "ERR", "warn": 0, "fail": 0, "ok": 0,
                            "error": str(exc)})
            had_error = True
    return results, had_error


# ---------------- 渲染 ----------------

STAGE_LABEL = {True: "完成", None: "未声明", False: "未完成", "通过": "通过", "待审": "待审", "打回": "打回"}
ROLE_CLS = {"完成": "done", "进行中": "doing", "待授标": "todo", "打回": "bad"}
GATE_CLS = {"PASS": "done", "FAIL": "bad", "ERR": "unknown"}
ROLE_LETTER = {"Opus": "O", "Sol": "S", "Terra": "T", "Luna": "L"}


def stage_state(value):
    if value is True or value == "通过":
        return "done", STAGE_LABEL.get(value, "完成")
    if value == "打回":
        return "bad", "打回"
    if value == "待审":
        return "doing", "待审"
    if value is False:
        return "todo", "未完成"
    return "unknown", "未声明"


def render(tasks, generated_at):
    # 任务树倒序：新任务在前（按 TASK-ID 内的日期降序）
    tasks = sorted(tasks, key=lambda t: t["id"], reverse=True)
    n = len(tasks)
    released = sum(1 for t in tasks if t.get("status") == "已放行")
    gate_bad = sum(1 for t in tasks if any(g.get("status") in ("FAIL", "ERR") for g in t.get("gates", [])))
    blocks_err = sum(1 for t in tasks for b in t.get("blocks", []) if not b.ok)
    # 横幅胶囊徽章
    bpills = (
        f'<span class="bpill">任务 {n} 个</span>'
        f'<span class="bpill">已放行 {released}</span>'
        f'<span class="bpill {"bpill-ok" if gate_bad == 0 else "bpill-bad"}">门禁异常 {gate_bad}</span>'
        f'<span class="bpill {"bpill-ok" if blocks_err == 0 else "bpill-warn"}">数据异常 {blocks_err}</span>'
    )
    # 大数字统计卡
    stats = f"""
    <div class="stat"><span class="stat-icon ic-blue">&#9633;</span>
      <div><span class="stat-num">{n}</span><span class="stat-label">协作任务</span></div></div>
    <div class="stat"><span class="stat-icon ic-green">&#10003;</span>
      <div><span class="stat-num">{released}</span><span class="stat-label">已放行任务</span></div></div>
    <div class="stat"><span class="stat-icon {'ic-red' if gate_bad else 'ic-green'}">{'&#33;' if gate_bad else '&#10003;'}</span>
      <div><span class="stat-num">{gate_bad}</span><span class="stat-label">门禁未通过</span></div></div>
    <div class="stat"><span class="stat-icon {'ic-amber' if blocks_err else 'ic-green'}">{'&#9650;' if blocks_err else '&#10003;'}</span>
      <div><span class="stat-num">{blocks_err}</span><span class="stat-label">数据异常块</span></div></div>"""
    # 告警条（仿参考图的黄色提醒条）
    alert = ""
    if gate_bad:
        bad_names = "、".join(sorted({g["label"] for t in tasks for g in t.get("gates", []) if g.get("status") in ("FAIL", "ERR")}))
        alert = (f'<div class="alert"><span class="alert-ico">&#9888;</span>'
                 f'<span>有 {gate_bad} 个任务存在未通过门禁（{esc(bad_names)}）——处理完再放行，门禁不豁免。</span></div>')
    elif blocks_err:
        alert = ('<div class="alert"><span class="alert-ico">&#9888;</span>'
                 '<span>看板含"未声明/数据异常"块——多为模板收紧前的历史记录，属设计行为，点开卡片可查原因。</span></div>')

    cards = []
    for t in tasks:
        blocks_html = "".join(
            f'<div class="block-err">⚠ {esc(b.label)} 数据异常：{esc(b.error)}</div>'
            for b in t["blocks"] if not b.ok
        )
        # 五阶段步进条：灰色/蓝色（未完成、待审）节点可点击，就地展开未完成原因
        if t["stages"]:
            step_html = ""
            step_whys = t.get("stage_whys") or {}
            for i, s in enumerate(STAGES):
                state, txt = stage_state(t["stages"].get(s))
                why = step_whys.get(s) or ""
                inner = (
                    f'<span class="step-node"><span class="step-dot"></span></span>'
                    f'<span class="step-body"><span class="step-state">{txt}</span>'
                    f'<span class="step-name">{esc(s)}</span></span>'
                )
                if why:
                    step_html += (
                        f'<button type="button" class="step {state} has-why"'
                        f' data-step="{esc(t["id"])}:{i}" data-name="{esc(s)}" data-state="{esc(txt)}"'
                        f' data-state-cls="{state}" data-why="{esc(why)}" aria-expanded="false"'
                        f' title="点击查看未完成原因">{inner}'
                        f'<span class="step-more" aria-hidden="true">?</span></button>'
                    )
                else:
                    step_html += f'<div class="step {state}">{inner}</div>'
                if i < len(STAGES) - 1:
                    step_html += f'<div class="step-link {state}"></div>'
            stages_html = (
                f'<div class="steps">{step_html}</div>'
                f'<div class="step-why" data-why-of="{esc(t["id"])}" hidden>'
                f'<div class="step-why-head"><span class="step-why-name"></span>'
                f'<span class="pill sm doing step-why-state"></span>'
                f'<button type="button" class="step-why-close" title="收起">&#10005;</button></div>'
                f'<p class="step-why-body"></p></div>'
            )
        else:
            stages_html = '<div class="block-err">⚠ 五阶段 数据异常</div>'
        notes_html = "".join(
            f'<div class="stage-note">⚠ {esc(n)}</div>' for n in (t.get("stage_notes") or [])
        )
        # 门禁灯卡
        gates = t.get("gates") or []
        gates_html = "".join(
            f'<div class="gate-card {GATE_CLS.get(g["status"], "unknown")}">'
            f'<span class="gate-dot"></span>'
            f'<div class="gate-info"><span class="gate-label">{esc(g["label"])}</span>'
            f'<span class="gate-counts">OK {g["ok"]} · WARN {g["warn"]} · FAIL {g["fail"]}</span></div>'
            f'<span class="gate-status">{g["status"]}</span></div>'
            for g in gates
        ) or '<div class="block-err">⚠ 门禁结果缺失</div>'
        # 角色卡
        roles_html = "".join(
            f'<div class="role-card">'
            f'<span class="role-avatar">{ROLE_LETTER.get(r["role"], "?")}</span>'
            f'<div class="role-info"><span class="role-name">{esc(r["role"])}</span>'
            f'<span class="role-deliv" title="{esc(r["raw"])}">{esc(r["deliverable"])}</span></div>'
            f'<span class="pill {ROLE_CLS.get(r["status"], "unknown")}">{esc(r["status"])}</span></div>'
            for r in t["roles"]
        ) or '<div class="block-err">⚠ 分工表 数据异常</div>'
        dec = t.get("decisions") or {}
        if dec:
            fail_badge = (f'<span class="badge {"b-bad" if dec.get("fail") else "b-dim"}">FAIL {dec.get("fail", 0)}</span>'
                          f'<span class="badge {"b-warn" if dec.get("warn") else "b-dim"}">WARN {dec.get("warn", 0)}</span>')
            last = dec.get("last")
            if last:
                date_txt = f"{last[0]}-{last[1]}-{last[2]}"
                time_txt = f" {last[3]}:{last[4]}" if (last[3], last[4]) != ("00", "00") else ""
                last_txt = f'<span class="dec-last">最近决策 {date_txt}{time_txt}</span>'
            else:
                last_txt = ""
            dec_panel = (f'<div class="panel"><h3>决策日志{fail_badge}</h3>'
                         f'<p class="dec-body">共 <strong>{dec.get("total", 0)}</strong> 条决策记录{last_txt}'
                         f'　<span class="panel-hint">完整日志见「任务卡」产物</span></p></div>')
        else:
            dec_panel = ('<div class="panel"><h3>决策日志</h3>'
                         '<div class="block-err">⚠ 决策日志 数据异常</div></div>')
        arts = t.get("artifacts") or []
        tabs, panels = "", ""
        if arts:
            tabs = "".join(
                f'<button class="art-tab{" active" if i == 0 else ""}" data-task="{esc(t["id"])}" data-idx="{i}">'
                f'<span class="art-tab-name">{esc(a["label"])}</span>'
                f'<span class="art-tab-path">{esc(a["rel"])}</span></button>'
                for i, a in enumerate(arts)
            )
            panels = "".join(
                f'<div class="art-panel md-body{" active" if i == 0 else ""}" data-task="{esc(t["id"])}" data-idx="{i}">{a["html"]}</div>'
                for i, a in enumerate(arts)
            )
        status_cls = {"已放行": "done", "已打回": "bad", "未声明": "unknown"}.get(t["status"], "doing")
        cards.append((t, status_cls, f"""
<article class="card">
  <header class="card-head">
    <div class="card-title">
      <h2>{esc(t["id"])}</h2>
      <span class="pill {status_cls} big">{esc(t["status"])}</span>
    </div>
    <span class="card-sub">allowed_paths {t["paths"] if t["paths"] is not None else "数据异常"} 条　·　本地打开时产物链接可跳原文</span>
  </header>
  {blocks_html}
  {stages_html}
  {notes_html}
  {dec_panel}
  <div class="panel-duo">
    <div class="panel">
      <h3>门禁红绿灯</h3>
      <div class="gate-row">{gates_html}</div>
    </div>
    <div class="panel">
      <h3>角色分工</h3>
      <div class="role-grid">{roles_html}</div>
    </div>
  </div>
  <div class="panel">
    <h3>交付产物<span class="panel-hint">点击标签切换 · 本地打开时底部链接可跳原文</span></h3>
    <div class="art-tabs">{tabs if arts else '<div class="block-err">⚠ 产物内容 数据异常</div>'}</div>
    <div class="art-panels">{panels if arts else ''}</div>
  </div>
</article>"""))

    # 左侧任务树（倒序）+ 主区视图
    nav_items, views = "", ""
    for i, (t, status_cls, card_html) in enumerate(cards):
        tid = t["id"]
        m = re.search(r"(\d{4})(\d{2})(\d{2})", tid)
        date_txt = f"{int(m.group(2))}-{int(m.group(3))}" if m else "—"
        gdots = "".join(
            f'<i class="gdot {GATE_CLS.get(g["status"], "unknown")}" title="{esc(g["label"])} {g["status"]}"></i>'
            for g in (t.get("gates") or [])
        ) or '<i class="gdot unknown" title="门禁结果缺失"></i>'
        gates_fail = sum(1 for g in (t.get("gates") or []) if g.get("status") in ("FAIL", "ERR"))
        nav_items += (
            f'<button class="tnav-item{" active" if i == 0 else ""}" data-task="{esc(tid)}">'
            f'<span class="tnav-row"><span class="tnav-date">{esc(date_txt)}</span>'
            f'<span class="pill {status_cls} sm">{esc(t["status"])}</span></span>'
            f'<span class="tnav-id" title="{esc(tid)}">{esc(tid)}</span>'
            f'<span class="tnav-row tnav-gates">{gdots}'
            f'<span class="tnav-fail">{"FAIL " + str(gates_fail) if gates_fail else "门禁通过"}</span></span>'
            f'</button>'
        )
        views += f'<div class="task-view{" active" if i == 0 else ""}" data-task="{esc(tid)}">{card_html}</div>'

    return f"""<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>AI 多角色协作看板 · {esc(project_name())}</title>
<style>
:root {{
  --bg: #eef1f7; --card: #ffffff; --fg: #1c2333; --muted: #64748b; --border: #e3e8f0;
  --accent: #4f6ef7; --accent2: #7c3aed;
  --ok: #158449; --ok-bg: #e3f7ec;
  --info: #1660c4; --info-bg: #e4eefe;
  --bad: #c2273b; --bad-bg: #fdeaed;
  --warn: #8a5b00; --warn-bg: #fdf1d7;
  --unk: #64748b; --unk-bg: #eef0f4;
}}
@media (prefers-color-scheme: dark) {{
  :root {{
    --bg: #101318; --card: #1a1f27; --fg: #e6ebf3; --muted: #94a1b5; --border: #2b3340;
    --ok: #55d488; --ok-bg: #14301f;
    --info: #6cb0ff; --info-bg: #12283f;
    --bad: #ff8a97; --bad-bg: #3c1218;
    --warn: #ffc95c; --warn-bg: #36290a;
    --unk: #94a1b5; --unk-bg: #262c36;
  }}
}}
* {{ box-sizing: border-box; }}
body {{ margin: 0; padding: 20px 24px 48px; background: var(--bg); color: var(--fg);
       font: 14px/1.6 "Segoe UI", "PingFang SC", "Microsoft YaHei", sans-serif; }}
.wrap {{ width: 100%; margin: 0 auto; }}

/* 左树 + 主区布局 */
.layout {{ display: flex; gap: 18px; align-items: flex-start; }}
.sidebar {{ flex: 0 0 224px; position: sticky; top: 24px;
           background: var(--card); border: 1px solid var(--border); border-radius: 14px;
           padding: 14px 12px; box-shadow: 0 2px 10px rgba(15, 23, 42, .06);
           max-height: calc(100vh - 48px); overflow-y: auto; }}
.side-head {{ display: flex; align-items: center; justify-content: space-between;
             font-size: 14px; font-weight: 700; padding: 2px 6px 0; }}
.side-count {{ background: var(--info-bg); color: var(--info); font-size: 12px; font-weight: 700;
              padding: 1px 10px; border-radius: 999px; }}
.side-hint {{ margin: 4px 6px 10px; font-size: 11.5px; color: var(--muted); }}
.side-empty {{ font-size: 12px; color: var(--muted); padding: 8px 6px; }}
.tnav {{ display: flex; flex-direction: column; gap: 6px; }}
.tnav-item {{ appearance: none; text-align: left; cursor: pointer; font: inherit;
             background: transparent; border: 1px solid transparent; border-radius: 10px;
             padding: 9px 10px 9px 12px; display: flex; flex-direction: column; gap: 4px;
             color: var(--fg); position: relative; transition: background .15s, border-color .15s; }}
.tnav-item::before {{ content: ""; position: absolute; left: 0; top: 12px; bottom: 12px;
                     width: 3px; border-radius: 3px; background: transparent; }}
.tnav-item:hover {{ background: color-mix(in srgb, var(--accent) 7%, transparent); }}
.tnav-item.active {{ background: color-mix(in srgb, var(--accent) 11%, transparent);
                    border-color: color-mix(in srgb, var(--accent) 35%, transparent); }}
.tnav-item.active::before {{ background: linear-gradient(var(--accent), var(--accent2)); }}
.tnav-row {{ display: flex; align-items: center; justify-content: space-between; gap: 8px; }}
.tnav-date {{ font-size: 11.5px; font-weight: 700; color: var(--muted); letter-spacing: .3px; }}
.tnav-id {{ font-size: 12.5px; font-weight: 600; line-height: 1.3;
           overflow-wrap: anywhere; }}
.tnav-item.active .tnav-id {{ color: var(--accent); }}
.tnav-gates {{ justify-content: flex-start; gap: 5px; }}
.tnav-fail {{ font-size: 11px; color: var(--muted); margin-left: 2px; }}
.gdot {{ width: 7px; height: 7px; border-radius: 50%; display: inline-block; flex: 0 0 auto; background: var(--unk); }}
.gdot.ok {{ background: var(--ok); }}
.gdot.bad {{ background: var(--bad); }}
.gdot.err {{ background: var(--warn); }}
.gdot.unknown {{ background: var(--unk); }}
.pill.sm {{ font-size: 11px; padding: 1px 9px; }}
.main {{ flex: 1 1 auto; min-width: 0; }}
.task-view {{ display: none; }}
.task-view.active {{ display: block; animation: fadein .18s ease-out; }}
@keyframes fadein {{ from {{ opacity: 0; transform: translateY(4px); }} to {{ opacity: 1; transform: none; }} }}
@media (max-width: 760px) {{
  .layout {{ flex-direction: column; }}
  .sidebar {{ position: static; flex: 1 1 auto; width: 100%; max-height: none; }}
  .tnav {{ flex-direction: row; overflow-x: auto; gap: 8px; padding-bottom: 4px; }}
  .tnav-item {{ min-width: 190px; flex: 0 0 auto; }}
}}

/* 顶部横幅 */
.banner {{ background: linear-gradient(120deg, var(--accent), var(--accent2));
          border-radius: 16px; padding: 26px 30px; color: #fff; margin-bottom: 22px;
          box-shadow: 0 8px 24px rgba(79, 110, 247, .25); }}
.banner h1 {{ margin: 0 0 6px; font-size: 22px; letter-spacing: .5px; }}
.banner .banner-meta {{ font-size: 12px; opacity: .85; }}
.bpills {{ display: flex; gap: 10px; margin-top: 16px; flex-wrap: wrap; }}
.bpill {{ background: rgba(255,255,255,.18); border: 1px solid rgba(255,255,255,.32);
         border-radius: 999px; padding: 6px 16px; font-size: 13px; font-weight: 600;
         backdrop-filter: blur(4px); }}
.bpill-ok {{ background: rgba(90, 220, 140, .25); border-color: rgba(90, 220, 140, .55); }}
.bpill-bad {{ background: rgba(255, 110, 125, .28); border-color: rgba(255, 110, 125, .6); }}
.bpill-warn {{ background: rgba(255, 200, 90, .28); border-color: rgba(255, 200, 90, .6); }}

/* 大数字统计卡 */
.stats {{ display: grid; grid-template-columns: repeat(auto-fit, minmax(170px, 1fr));
         gap: 12px; margin-bottom: 18px; }}
.stat {{ background: var(--card); border: 1px solid var(--border); border-radius: 16px;
        padding: 16px 18px; display: flex; align-items: center; gap: 14px;
        box-shadow: 0 2px 10px rgba(15, 23, 42, .06); }}
.stat-icon {{ width: 44px; height: 44px; border-radius: 12px; flex: 0 0 auto;
             display: flex; align-items: center; justify-content: center;
             font-size: 19px; font-weight: 700; }}
.ic-blue {{ background: var(--info-bg); color: var(--info); }}
.ic-green {{ background: var(--ok-bg); color: var(--ok); }}
.ic-red {{ background: var(--bad-bg); color: var(--bad); }}
.ic-amber {{ background: var(--warn-bg); color: var(--warn); }}
.stat-num {{ display: block; font-size: 22px; font-weight: 800; line-height: 1.15; }}
.stat-label {{ font-size: 12px; color: var(--muted); }}

/* 告警条 */
.alert {{ background: var(--warn-bg); color: var(--warn); border-radius: 14px;
         padding: 13px 18px; display: flex; gap: 12px; align-items: center;
         font-size: 13.5px; margin-bottom: 18px; }}
.alert-ico {{ font-size: 16px; flex: 0 0 auto; }}

/* 任务卡 */
.card {{ background: var(--card); border: 1px solid var(--border); border-radius: 14px;
        padding: 20px 24px 22px; margin-bottom: 20px; box-shadow: 0 2px 10px rgba(15, 23, 42, .06); }}
.card-head {{ display: flex; flex-direction: column; gap: 4px; margin-bottom: 6px;
             border-bottom: 1px solid var(--border); padding-bottom: 12px; }}
.card-title {{ display: flex; align-items: center; gap: 12px; flex-wrap: wrap; }}
.card-title h2 {{ margin: 0; font-size: 17px; }}
.card-sub {{ font-size: 12px; color: var(--muted); }}
.pill {{ display: inline-block; padding: 2px 12px; border-radius: 999px; font-size: 12px; white-space: nowrap; }}
.pill.big {{ font-size: 13px; padding: 3px 14px; font-weight: 600; }}
.pill.done {{ background: var(--ok-bg); color: var(--ok); }}
.pill.doing {{ background: var(--info-bg); color: var(--info); }}
.pill.bad {{ background: var(--bad-bg); color: var(--bad); }}
.pill.todo {{ background: transparent; color: var(--muted); border: 1px dashed var(--border); }}
.pill.unknown {{ background: var(--unk-bg); color: var(--unk); }}

/* 五阶段步进条（窄屏换行，不挤压阶段名） */
.steps {{ display: flex; align-items: stretch; margin: 18px 0 20px; flex-wrap: wrap; row-gap: 10px; }}
.step {{ display: flex; align-items: center; gap: 8px; flex: 0 1 auto; }}
.step-node {{ position: relative; width: 34px; height: 34px; border-radius: 50%;
             display: flex; align-items: center; justify-content: center;
             background: var(--unk-bg); flex: 0 0 auto; }}
.step-dot {{ width: 14px; height: 14px; border-radius: 50%; background: var(--unk); opacity: .55; }}
.step.done .step-node {{ background: var(--ok-bg); }}
.step.done .step-dot {{ background: var(--ok); opacity: 1; box-shadow: 0 0 0 4px color-mix(in srgb, var(--ok) 18%, transparent); }}
.step.doing .step-node {{ background: var(--info-bg); }}
.step.doing .step-dot {{ background: var(--info); opacity: 1; box-shadow: 0 0 0 4px color-mix(in srgb, var(--info) 18%, transparent); }}
.step.bad .step-node {{ background: var(--bad-bg); }}
.step.bad .step-dot {{ background: var(--bad); opacity: 1; }}
.step.todo .step-node {{ background: transparent; border: 1.5px dashed var(--border); }}
.step.todo .step-dot {{ background: transparent; border: 1.5px dashed var(--muted); }}
.step-body {{ display: flex; flex-direction: column; line-height: 1.3; margin-right: 4px; }}
.step-state {{ font-size: 12px; font-weight: 600; }}
.step.done .step-state {{ color: var(--ok); }}
.step.doing .step-state {{ color: var(--info); }}
.step.bad .step-state {{ color: var(--bad); }}
.step.todo .step-state {{ color: var(--muted); }}
.step.unknown .step-state {{ color: var(--unk); }}
.step-name {{ font-size: 12px; color: var(--muted); }}
.step-link {{ flex: 1 1 20px; height: 2px; min-width: 14px; background: var(--border);
             align-self: center; margin: 0 4px; border-radius: 2px; }}
.step-link.done {{ background: var(--ok); opacity: .5; }}
/* 未完成/待审阶段：可点击，就地展开未完成原因 */
button.step {{ background: none; border: 0; padding: 4px 8px; margin: -4px 0; border-radius: 12px;
              font: inherit; color: inherit; text-align: left; cursor: default; transition: background .15s; }}
button.step.has-why {{ cursor: pointer; }}
button.step.has-why:hover {{ background: color-mix(in srgb, var(--accent) 8%, transparent); }}
button.step.has-why.selected {{ background: color-mix(in srgb, var(--accent) 13%, transparent);
                               box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--accent) 38%, transparent); }}
/* 未完成阶段的问号徽标：点了才展开原因，不占字数 */
.step-more {{ flex: 0 0 auto; width: 15px; height: 15px; border-radius: 50%;
              border: 1px solid currentColor; color: var(--accent);
              display: inline-flex; align-items: center; justify-content: center;
              font-size: 10px; font-weight: 700; line-height: 1; }}
button.step.has-why:hover .step-more {{ background: color-mix(in srgb, var(--accent) 16%, transparent); }}
button.step.todo .step-more, button.step.unknown .step-more {{ color: var(--muted); }}
button.step.bad .step-more {{ color: var(--bad); }}
.step-why {{ margin: -2px 0 12px; padding: 12px 14px; border-radius: 12px;
            background: var(--card); border: 1px solid color-mix(in srgb, var(--warn) 42%, var(--border));
            border-left: 4px solid var(--warn);
            box-shadow: 0 3px 12px rgba(15, 23, 42, .07);
            animation: fadein .16s ease; }}
.step-why-head {{ display: flex; align-items: center; gap: 10px; margin-bottom: 6px; }}
.step-why-name {{ font-size: 13.5px; font-weight: 700; color: var(--fg); }}
.step-why-name::before {{ content: "\\26A0\\FE0E"; color: var(--warn); margin-right: 6px; }}
.step-why-close {{ margin-left: auto; background: none; border: 0; cursor: pointer; color: var(--muted);
                  font: inherit; font-size: 14px; line-height: 1; padding: 3px 6px; border-radius: 6px; }}
.step-why-close:hover {{ color: var(--fg); background: color-mix(in srgb, var(--fg) 8%, transparent); }}
.step-why-body {{ margin: 0; font-size: 13px; color: var(--fg); white-space: pre-line; word-break: break-word; }}
/* 阶段提示：绿了但仍有遗留（如代码未提交、截图未落盘），不阻塞放行 */
.stage-note {{ font-size: 12px; color: var(--warn); background: var(--warn-bg);
              border-left: 3px solid var(--warn); border-radius: 6px;
              padding: 6px 10px; margin: -8px 0 8px; }}
@media (max-width: 980px) {{ .step-link {{ display: none; }} .steps {{ gap: 10px 18px; }} }}
/* 中等宽度：侧栏收窄、卡片内边距收紧，把宽度让给内容 */
@media (max-width: 980px) {{
  body {{ padding: 16px 14px 40px; }}
  .sidebar {{ flex: 0 0 188px; padding: 12px 10px; }}
  .card {{ padding: 16px 16px 18px; }}
  .banner {{ padding: 20px 20px; }}
}}

/* 面板 */
.panel {{ margin-top: 18px; }}
/* 宽屏把「门禁 + 角色」并排，压纵向长度、用足横向空间 */
.panel-duo {{ display: grid; grid-template-columns: 1fr; gap: 0 22px; }}
@media (min-width: 1180px) {{ .panel-duo {{ grid-template-columns: 1fr 1fr; }} }}
.panel h3 {{ font-size: 15px; font-weight: 700; color: var(--fg); margin: 0 0 10px;
            display: flex; align-items: center; gap: 10px; }}
.panel h3::before {{ content: ""; width: 4px; height: 17px; border-radius: 2px; flex: 0 0 auto;
                    background: linear-gradient(180deg, var(--accent), var(--accent2)); }}
.panel-hint {{ font-weight: 400; font-size: 11.5px; color: var(--muted); }}
.badge {{ background: var(--unk-bg); color: var(--unk); border-radius: 999px;
         padding: 2px 10px; font-size: 11.5px; font-weight: 700; }}
.b-bad {{ background: var(--bad-bg); color: var(--bad); }}
.b-warn {{ background: var(--warn-bg); color: var(--warn); }}
.b-dim {{ background: var(--unk-bg); color: var(--muted); font-weight: 600; }}
.dec-body {{ margin: 0; font-size: 13px; color: var(--muted); }}
.dec-body strong {{ color: var(--fg); font-size: 14px; }}
.dec-last {{ margin-left: 10px; background: var(--unk-bg); color: var(--unk);
            border-radius: 6px; padding: 2px 8px; font-size: 11.5px; }}
.gate-row {{ display: grid; grid-template-columns: repeat(auto-fit, minmax(210px, 1fr)); gap: 10px; }}
.gate-card {{ display: flex; align-items: center; gap: 10px; border: 1px solid var(--border);
             border-radius: 10px; padding: 10px 14px; }}
.gate-dot {{ width: 10px; height: 10px; border-radius: 50%; background: var(--unk); flex: 0 0 auto; }}
.gate-card.done .gate-dot {{ background: var(--ok); box-shadow: 0 0 0 3px color-mix(in srgb, var(--ok) 20%, transparent); }}
.gate-card.bad .gate-dot {{ background: var(--bad); box-shadow: 0 0 0 3px color-mix(in srgb, var(--bad) 20%, transparent); }}
.gate-card.unknown .gate-dot {{ background: var(--unk); }}
.gate-info {{ display: flex; flex-direction: column; line-height: 1.35; flex: 1; }}
.gate-label {{ font-size: 13px; font-weight: 600; }}
.gate-counts {{ font-size: 11px; color: var(--muted); }}
.gate-status {{ font-size: 12px; font-weight: 700; }}
.gate-card.done .gate-status {{ color: var(--ok); }}
.gate-card.bad .gate-status {{ color: var(--bad); }}
.gate-card.unknown .gate-status {{ color: var(--unk); }}

/* 角色卡 */
.role-grid {{ display: grid; grid-template-columns: repeat(auto-fit, minmax(200px, 1fr)); gap: 10px; }}
.role-card {{ border: 1px solid var(--border); border-radius: 10px; padding: 10px 12px;
             display: flex; align-items: center; gap: 10px; }}
.role-avatar {{ width: 30px; height: 30px; border-radius: 8px; flex: 0 0 auto;
               display: flex; align-items: center; justify-content: center;
               font-weight: 700; font-size: 13px; color: #fff;
               background: linear-gradient(135deg, var(--accent), var(--accent2)); }}
.role-info {{ display: flex; flex-direction: column; line-height: 1.3; flex: 1; min-width: 0; }}
.role-name {{ font-size: 13px; font-weight: 600; }}
.role-deliv {{ font-size: 11px; color: var(--muted); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }}

/* 产物横向标签页 */
.art-tabs {{ display: grid; grid-template-columns: repeat(auto-fit, minmax(158px, 1fr)); gap: 10px; }}
.art-tab {{ background: var(--card); border: 1.5px solid var(--border); border-radius: 12px;
           padding: 12px 10px; cursor: pointer; text-align: center; font: inherit;
           display: flex; flex-direction: column; gap: 4px; align-items: center;
           transition: all .15s; color: var(--fg); }}
.art-tab:hover {{ border-color: var(--accent); background: color-mix(in srgb, var(--accent) 5%, var(--card)); }}
.art-tab.active {{ border-color: var(--accent);
                  background: color-mix(in srgb, var(--accent) 10%, var(--card));
                  box-shadow: 0 3px 10px color-mix(in srgb, var(--accent) 22%, transparent); }}
.art-tab-name {{ font-size: 13px; font-weight: 700; color: var(--fg); }}
.art-tab.active .art-tab-name {{ color: var(--accent); }}
.art-tab-path {{ font-size: 10.5px; color: var(--muted); max-width: 100%;
                overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }}
.art-panels {{ position: relative; margin-top: 4px; }}
.art-panel {{ display: none; border: 1px solid var(--border); border-radius: 12px;
             overflow-x: auto;
             padding: 6px 18px 14px; background: var(--card); }}
.art-panel.active {{ display: block; animation: fadein .18s ease; }}
@keyframes fadein {{ from {{ opacity: 0; transform: translateY(4px); }} to {{ opacity: 1; }} }}

/* 渲染后的 markdown */
.md-body {{ font-size: 13.5px; }}
.md-h {{ color: var(--fg); margin: 16px 0 8px; line-height: 1.35; }}
h2.md-h {{ font-size: 16px; border-left: 3px solid var(--accent); padding-left: 10px; }}
h3.md-h {{ font-size: 14.5px; }}
h4.md-h {{ font-size: 13.5px; color: var(--muted); }}
.md-p {{ margin: 8px 0; }}
.md-table {{ width: 100%; border-collapse: collapse; font-size: 12.5px; margin: 10px 0;
            border: 1px solid var(--border); border-radius: 8px; overflow: hidden; }}
.md-table th {{ background: color-mix(in srgb, var(--accent) 8%, var(--card));
               color: var(--fg); font-weight: 600; }}
.md-table th, .md-table td {{ padding: 6px 10px; border-bottom: 1px solid var(--border);
                             text-align: left; vertical-align: top; }}
.md-table tbody tr:nth-child(even) {{ background: color-mix(in srgb, var(--muted) 6%, transparent); }}
.md-table tbody tr:last-child td {{ border-bottom: none; }}
.md-code {{ background: color-mix(in srgb, var(--fg) 6%, var(--card)); border: 1px solid var(--border);
           border-radius: 8px; padding: 10px 12px; font: 12px/1.6 Consolas, "JetBrains Mono", monospace;
           overflow: auto; white-space: pre; margin: 10px 0; }}
.md-ul, .md-ol {{ margin: 8px 0; padding-left: 22px; }}
.md-ul li, .md-ol li {{ margin: 3px 0; }}
.md-quote {{ border-left: 3px solid var(--accent); background: color-mix(in srgb, var(--accent) 6%, var(--card));
            margin: 10px 0; padding: 8px 12px; border-radius: 0 8px 8px 0; color: var(--muted); }}
.md-hr {{ border: none; border-top: 1px solid var(--border); margin: 14px 0; }}
.md-body code {{ background: color-mix(in srgb, var(--fg) 8%, var(--card));
                border-radius: 4px; padding: 1px 6px; font: 12px Consolas, monospace; color: var(--accent); }}
.md-body strong {{ color: var(--fg); }}

.links {{ margin: 10px 0 0; font-size: 12px; }}
.links a {{ color: var(--accent); text-decoration: none; }}
.links a:hover {{ text-decoration: underline; }}
.muted {{ color: var(--muted); }}
.block-err {{ background: var(--warn-bg); color: var(--warn); border-left: 3px solid var(--warn);
             padding: 6px 10px; font-size: 12px; margin: 8px 0; border-radius: 0 6px 6px 0; }}

/* 返回顶部（常驻显示；锚点跳转不依赖 JS 滚动 API，预览面板 iframe 内也可用） */
#backtop {{ position: fixed; right: 26px; bottom: 30px; width: 46px; height: 46px;
           display: flex; align-items: center; justify-content: center;
           border-radius: 50%; border: none; cursor: pointer; font-size: 20px;
           color: #fff; background: linear-gradient(135deg, var(--accent), var(--accent2));
           box-shadow: 0 6px 18px rgba(79, 110, 247, .4); z-index: 99;
           text-decoration: none; }}
#backtop:hover {{ filter: brightness(1.1); transform: scale(1.06); }}
#backtop:active {{ transform: scale(.94); }}
</style>
</head>
<body>
<div class="wrap">
<a id="top"></a>
<div class="banner">
  <h1>AI 多角色协作看板</h1>
  <p class="banner-meta">{esc(project_name())}　·　生成时间 {esc(generated_at)}　·　数据来源 .ai-collab/tasks/（task.md + trace.json）+ 四道门禁实跑　·　重生成：python .ai-collab/gates/gen_dashboard.py</p>
  <div class="bpills">{bpills}</div>
</div>
<div class="stats">{stats}</div>
{alert}
<div class="layout">
  <aside class="sidebar">
    <div class="side-head"><span>任务树</span><span class="side-count">{n}</span></div>
    <p class="side-hint">按时间倒序 · 新任务在最上</p>
    <nav class="tnav">{nav_items or '<div class="side-empty">暂无任务</div>'}</nav>
  </aside>
  <main class="main">
    {views if cards else '<div class="card">暂无任务：.ai-collab/tasks/ 下没有任务目录</div>'}
  </main>
</div>
</div>
<script>
document.addEventListener("click", function (e) {{
  // 未完成阶段：点击就地展开原因（再点一次或点 × 收起）
  var stepBtn = e.target.closest(".step.has-why");
  var closeBtn = e.target.closest(".step-why-close");
  if (stepBtn || closeBtn) {{
    var box = (stepBtn || closeBtn).closest(".card");
    var panel = box && box.querySelector(".step-why");
    if (panel) {{
      var opening = !!stepBtn && (panel.hidden || panel.dataset.src !== stepBtn.dataset.step);
      box.querySelectorAll(".step.has-why").forEach(function (b) {{
        b.classList.remove("selected");
        b.setAttribute("aria-expanded", "false");
      }});
      if (opening) {{
        panel.hidden = false;
        panel.dataset.src = stepBtn.dataset.step;
        stepBtn.classList.add("selected");
        stepBtn.setAttribute("aria-expanded", "true");
        panel.querySelector(".step-why-name").textContent = stepBtn.dataset.name;
        panel.querySelector(".step-why-body").textContent = stepBtn.dataset.why;
        var st = panel.querySelector(".step-why-state");
        st.textContent = stepBtn.dataset.state;
        st.className = "pill sm step-why-state " + (stepBtn.dataset.stateCls || "doing");
        try {{ panel.scrollIntoView({{ block: "nearest", behavior: "smooth" }}); }} catch (err) {{}}
      }} else {{
        panel.hidden = true;
        panel.dataset.src = "";
      }}
      return;
    }}
  }}
  // 左侧任务树切换
  var nav = e.target.closest(".tnav-item");
  if (nav) {{
    var tid = nav.dataset.task;
    document.querySelectorAll(".tnav-item").forEach(function (b) {{
      b.classList.toggle("active", b === nav);
    }});
    document.querySelectorAll(".task-view").forEach(function (v) {{
      v.classList.toggle("active", v.dataset.task === tid);
    }});
    window.scrollTo({{ top: 0, behavior: "smooth" }});
    return;
  }}
  // 产物标签切换
  var tab = e.target.closest(".art-tab");
  if (!tab) return;
  var task = tab.dataset.task, idx = tab.dataset.idx;
  var root = tab.closest(".panel");
  root.querySelectorAll(".art-tab").forEach(function (b) {{ b.classList.toggle("active", b === tab); }});
  root.querySelectorAll(".art-panel").forEach(function (p) {{
    p.classList.toggle("active", p.dataset.task === task && p.dataset.idx === idx);
  }});
}});
(function () {{
  var btn = document.getElementById("backtop");
  // 锚点跳转为主（原生、稳），JS 平滑滚动为辅（体验佳、支持时生效）
  btn.addEventListener("click", function (ev) {{
    ev.preventDefault();
    try {{ window.scrollTo({{ top: 0, behavior: "smooth" }}); }} catch (e) {{}}
    try {{
      if (window.parent && window.parent !== window) {{
        window.parent.scrollTo({{ top: 0, behavior: "smooth" }});
      }}
    }} catch (e) {{}}
    // JS 滚动不可用的环境兜底：原生锚点跳转
    setTimeout(function () {{ location.hash = ""; location.hash = "top"; }}, 80);
  }});
}})();
</script>
<a id="backtop" href="#top" title="返回顶部">&#8593;</a>
</body>
</html>"""


def main():
    generated_at = datetime.datetime.now().strftime("%Y-%m-%d %H:%M:%S")
    if not TASKS_DIR.exists():
        print(f"[ERR] 任务目录不存在: {TASKS_DIR}")
        return 2

    task_dirs = sorted(p for p in TASKS_DIR.iterdir() if p.is_dir() and not p.name.startswith("."))
    tasks, degraded = [], False
    for td in task_dirs:
        try:
            t = load_task(td)
        except Exception as exc:  # noqa: BLE001 —— 单任务整体失败也不拖垮看板
            b = Block("整卡解析")
            b.error = f"{type(exc).__name__}: {exc}"
            t = {"id": td.name, "status": "未声明", "blocks": [b],
                 "stages": None, "roles": [], "decisions": None, "paths": None, "links": [],
                 "artifacts": [], "gates": []}
            degraded = True
        # 门禁实跑（真实红绿灯；失败不中断）
        if any(b.ok for b in t["blocks"]):
            gates, g_err = run_gates(t["id"])
            t["gates"] = gates
            if g_err:
                degraded = True
        if any(not b.ok for b in t["blocks"]) or t["status"] == "未声明":
            degraded = True
        tasks.append(t)

    html_text = render(tasks, generated_at)
    tmp = DASHBOARD_PATH.with_suffix(".tmp")
    tmp.write_text(html_text, encoding="utf-8")
    tmp.replace(DASHBOARD_PATH)

    print(f"[INFO] 看板已生成: {DASHBOARD_PATH}")
    print(f"[INFO] 任务数: {len(tasks)}")
    for t in tasks:
        errs = [b for b in t["blocks"] if not b.ok]
        flag = "（含数据异常块）" if errs else ""
        print(f"  {t['id']}: 状态={t['status']} 门禁={'/'.join(g['status'] for g in t.get('gates', []))} {flag}")
    return 1 if degraded else 0


if __name__ == "__main__":
    sys.exit(main())

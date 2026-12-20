#!/usr/bin/env python3
"""门禁 0/4：开工准入校验。开工前必过，不通过则不允许进入实现阶段。

检查项（每条对应 roles/*.md 的开工条件，缺一不可）：
  1. 契约完整：四件套齐全且 check_contract.py 通过
  2. 验收左移留痕：task.md 记录了验收场景的评审时间与评审人
  3. 变更半径显式：allowed_paths 逐条列出，不含大范围通配
  4. 分工已授标：分工表状态不得停留在"待授标"
  5. 基线可溯：task.md 记录开工时的基线 commit

分流规则：
  - 在途任务（待契约评审/实现中/验收中/已打回）：任一项缺失记 FAIL，阻断开工
  - 已放行任务：缺项记 WARN（回溯提示），不阻断——历史合规由放行时的门禁负责

用法: python .ai-collab/gates/check_ready.py <task-id>
退出码: 0=PASS  1=FAIL  2=参数/环境错误
"""
import re
import subprocess
import sys
from pathlib import Path

PROJECT_ROOT = Path(__file__).resolve().parents[2]
GATES_DIR = Path(__file__).resolve().parent
TASKS_DIR = PROJECT_ROOT / ".ai-collab" / "tasks"

# task.md 中必须出现的一个字面量：验收场景评审留痕
REVIEW_MARKER = "验收场景评审"
# 分工表里视为"未授标"的状态
NOT_ASSIGNED = ("待授标", "未授标")
# allowed_paths 里的大范围通配标记
BROAD_MARKER = "**"
# 豁免前缀：.ai-collab 协作产物目录
ALLOWED_BROAD_PREFIXES = (".ai-collab/",)


def read_text(path):
    try:
        return path.read_text(encoding="utf-8", errors="replace")
    except OSError:
        return ""


def task_status(task_text):
    """从 task.md 头部表格提取任务状态。"""
    for line in task_text.splitlines()[:30]:
        stripped = line.strip()
        if stripped.startswith("|"):
            cells = [c.strip() for c in stripped.strip("|").split("|")]
            if len(cells) >= 2 and cells[0] == "状态":
                return cells[1]
    return ""


def extract_allowed_paths(task_text):
    """提取 allowed_paths 代码块内的条目。"""
    paths = []
    in_section = False
    in_block = False
    for line in task_text.splitlines():
        if not in_section:
            if "allowed_paths" in line:
                in_section = True
            continue
        stripped = line.strip()
        if stripped.startswith("```"):
            if in_block:
                break
            in_block = True
            continue
        if in_block and stripped:
            paths.append(stripped)
    return paths


def extract_baseline_commit(task_text):
    """从 task.md 提取基线 commit（形如「基线 commit: abc123」）。"""
    for line in task_text.splitlines():
        if "基线 commit" in line or "基线commit" in line:
            match = re.search(r"([0-9a-f]{7,40})", line)
            if match:
                return match.group(1)
    return None


def module_existed_at_baseline(path, baseline):
    """判断路径所属模块在基线 commit 时是否已存在。

    新建模块的整目录通配是合理的（模块本身是本任务产物），既有模块则不允许大通配。
    无法判定时返回 None（按不放行处理）。
    """
    if not baseline:
        return None
    parts = path.split("/")
    module = parts[0] if parts and parts[0] else None
    if not module or "." in module:
        return None

    top = subprocess.run(
        ["git", "ls-tree", "--name-only", baseline],
        cwd=PROJECT_ROOT, capture_output=True, text=True, encoding="utf-8", errors="replace",
    )
    if top.returncode != 0:
        return None
    top_level = {line.strip().split("/")[0] for line in top.stdout.splitlines() if line.strip()}
    if not top_level:
        return None
    if module in top_level:
        return True
    # 基线树中无该模块目录：视为本任务新建
    return False


def broad_pattern_allowed(path, baseline):
    """判断该路径的通配是否可豁免：仅限本任务新建的模块目录与 .ai-collab 协作产物。"""
    if path.startswith(ALLOWED_BROAD_PREFIXES):
        return True
    return module_existed_at_baseline(path, baseline) is False


def check_contract(task_id):
    """委托契约门禁，避免两处规则漂移。"""
    result = subprocess.run(
        [sys.executable, str(GATES_DIR / "check_contract.py"), task_id],
        cwd=PROJECT_ROOT, capture_output=True, text=True, encoding="utf-8", errors="replace",
    )
    return result.returncode == 0, result.stdout.strip()


def find_pending_roles(task_text):
    """找出分工表中仍处于"待授标"的角色。"""
    in_table = False
    pending = []
    for line in task_text.splitlines():
        stripped = line.strip()
        if stripped.startswith("| 角色 |") or "交付输入" in stripped:
            in_table = True
            continue
        if in_table:
            if not stripped.startswith("|"):
                if stripped.startswith("#"):
                    continue
                break
            cells = [c.strip() for c in stripped.strip("|").split("|")]
            if len(cells) >= 4 and cells[0] not in ("角色", "---"):
                if any(marker in cells[3] for marker in NOT_ASSIGNED):
                    pending.append(f"{cells[0]}={cells[3]}")
    return pending


def main():
    if len(sys.argv) != 2:
        print("[ERR] 用法: python check_ready.py <task-id>")
        return 2

    task_id = sys.argv[1]
    task_dir = TASKS_DIR / task_id
    if not task_dir.is_dir():
        print(f"[FAIL] 任务目录不存在: {task_dir}")
        return 1

    print(f"[INFO] 开工准入校验: {task_id}")
    print("[INFO] 规则来源：roles/sol.md 开工条件、roles/terra.md 评审留痕、roles/opus.md 授标")
    failed = False

    task_text = read_text(task_dir / "task.md")
    # 已放行任务不回溯阻断（历史合规由放行时的门禁负责），只提示；
    # 在途任务（待契约评审/实现中/验收中/已打回）缺项一律 FAIL，阻断开工。
    released = task_status(task_text) == "已放行"
    if released:
        print("  [INFO] 任务状态=已放行 —— 回溯检查只提示不阻断；在途任务缺项将阻断开工")

    def block(message, hint):
        """在途任务记 FAIL（阻断开工）；已放行任务记 WARN（回溯提示）。"""
        nonlocal failed
        if released:
            print(f"  [WARN] {message}")
            print(f"         {hint}")
        else:
            print(f"  [FAIL] {message}")
            print(f"         {hint}")
            failed = True

    # 1. 契约完整
    ok, detail = check_contract(task_id)
    if ok:
        print("  [OK]   契约完整（四件套齐全，check_contract 通过）")
    else:
        print("  [FAIL] 契约不完整 —— 不得开工")
        for line in detail.splitlines():
            print(f"         {line}")
        failed = True

    # 2. 验收左移留痕
    if REVIEW_MARKER in task_text:
        marker_line = next(
            (line.strip() for line in task_text.splitlines() if REVIEW_MARKER in line), ""
        )
        print(f"  [OK]   验收场景已评审留痕: {marker_line[:120]}")
    else:
        block("验收场景无评审留痕 —— 不得开工",
              f"规则：roles/terra.md「开工条件」—— task.md 须含「{REVIEW_MARKER}」记录（时间+评审人）")

    # 3. 变更半径显式
    baseline = extract_baseline_commit(task_text)
    paths = extract_allowed_paths(task_text)
    if not paths:
        block("allowed_paths 未声明 —— 不得开工",
              "规则：roles/opus.md「划变更半径」—— 逐条列出允许改的路径")
    else:
        broad = [
            p for p in paths
            if BROAD_MARKER in p and not broad_pattern_allowed(p, baseline)
        ]
        if broad:
            block(f"allowed_paths 含大范围通配: {', '.join(broad)} —— 不得开工",
                  "规则：roles/opus.md「划变更半径」—— 逐条列出，禁止 ** 大范围通配"
                  "（例外：本任务新建的模块目录、.ai-collab 协作产物）")
        else:
            print(f"  [OK]   变更半径显式（{len(paths)} 条，无大范围通配）")

    # 4. 分工已授标
    pending = find_pending_roles(task_text)
    if pending:
        block(f"分工未授标: {', '.join(pending)} —— 不得开工",
              "规则：roles/opus.md「分活规则」—— 授标时明确改哪些文件")
    else:
        print("  [OK]   分工已授标（分工表无待授标状态）")

    # 5. 基线可溯
    if baseline:
        print(f"  [OK]   基线 commit 已记录: {baseline}")
    else:
        block("未记录基线 commit —— 不得开工",
              "规则：记录开工时 HEAD，便于事后区分本任务改动与存量改动")

    if failed:
        print("[FAIL] 开工准入未通过 —— 不允许开工，请先补齐上述项")
        return 1
    print("[PASS] 开工准入通过 —— 可以授标 Sol 开工")
    return 0


if __name__ == "__main__":
    sys.exit(main())

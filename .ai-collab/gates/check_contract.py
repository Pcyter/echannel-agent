#!/usr/bin/env python3
"""门禁 1/3：契约完整性校验。检查任务四件套是否齐全、必填字段是否到位。

必填项与最少验收场景数由 .ai-collab/contracts/contract-rules.json 配置；
文件不存在时退回通用默认值（task/adr/api-contract/acceptance 四件套）。
用法: python .ai-collab/gates/check_contract.py <task-id>
退出码: 0=PASS  1=FAIL  2=参数/环境错误
"""
import json
import re
import sys
from pathlib import Path

PROJECT_ROOT = Path(__file__).resolve().parents[2]
TASKS_DIR = PROJECT_ROOT / ".ai-collab" / "tasks"
RULES_PATH = PROJECT_ROOT / ".ai-collab" / "contracts" / "contract-rules.json"

DEFAULT_RULES = {
    "required_files": {
        "task.md": ["task_id", "负责人", "状态", "allowed_paths"],
        "adr.md": ["## 背景", "## 决策", "## 后果"],
        "api-contract.md": ["## 端点清单"],
        "acceptance.feature": ["Feature:", "Scenario:"],
    },
    "min_scenarios": 3,
}


def load_rules():
    """规则外置：不同项目的四件套字段差异只改 json，不改脚本。"""
    if not RULES_PATH.exists():
        return DEFAULT_RULES
    try:
        loaded = json.loads(RULES_PATH.read_text(encoding="utf-8"))
    except json.JSONDecodeError as exc:
        print(f"[WARN] contract-rules.json 解析失败（{exc}），使用默认规则")
        return DEFAULT_RULES
    rules = dict(DEFAULT_RULES)
    rules.update(loaded)
    return rules


def main():
    if len(sys.argv) != 2:
        print("[ERR] 用法: python check_contract.py <task-id>")
        return 2

    task_id = sys.argv[1]
    task_dir = TASKS_DIR / task_id
    if not task_dir.is_dir():
        print(f"[FAIL] 任务目录不存在: {task_dir}")
        return 1

    rules = load_rules()
    required = rules.get("required_files") or DEFAULT_RULES["required_files"]
    min_scenarios = int(rules.get("min_scenarios", 3))

    print(f"[INFO] 契约完整性: {task_id}")
    failed = False

    for filename, needles in required.items():
        path = task_dir / filename
        if not path.exists():
            print(f"  [FAIL] 缺少 {filename}")
            failed = True
            continue
        text = path.read_text(encoding="utf-8", errors="replace")
        missing = [n for n in needles if n not in text]
        if missing:
            print(f"  [FAIL] {filename} 缺少必填项: {', '.join(missing)}")
            failed = True
        else:
            print(f"  [OK]   {filename} 齐全")

    scenario_count = 0
    feature = task_dir / "acceptance.feature"
    if feature.exists():
        text = feature.read_text(encoding="utf-8", errors="replace")
        scenario_count = len(re.findall(r"^\s*Scenario:", text, re.M))
        if scenario_count < min_scenarios:
            print(f"  [FAIL] 验收场景不足 {min_scenarios} 条（当前 {scenario_count}）")
            failed = True
        else:
            print(f"  [OK]   验收场景 {scenario_count} 条")

    # allowed_paths 不得出现顶层大范围通配
    task_md = task_dir / "task.md"
    if task_md.exists():
        text = task_md.read_text(encoding="utf-8", errors="replace")
        in_block = False
        for line in text.splitlines():
            if "allowed_paths" in line:
                in_block = True
                continue
            if in_block:
                stripped = line.strip()
                if stripped.startswith("```") and stripped:
                    in_block = False
                    continue
                if stripped.startswith("**") or stripped.endswith("/**"):
                    print(f"  [FAIL] allowed_paths 含大范围通配: {stripped}")
                    failed = True

    if failed:
        print(f"[FAIL] 契约校验未通过: {task_id} —— 不得开工")
        return 1
    print(f"[PASS] 契约校验通过: {task_id} —— 可授标 Sol / Terra / Luna")
    return 0


if __name__ == "__main__":
    sys.exit(main())

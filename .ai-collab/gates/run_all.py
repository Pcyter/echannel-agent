#!/usr/bin/env python3
"""一键跑四道门禁并汇总。

用法: python .ai-collab/gates/run_all.py <task-id>
退出码: 0=全 PASS  1=任一 FAIL  2=参数/环境错误
"""
import subprocess
import sys
from pathlib import Path

try:  # 输出被管道捕获时保持实时顺序，避免子进程输出盖过标题
    sys.stdout.reconfigure(line_buffering=True)
except Exception:  # noqa: BLE001
    pass

GATES_DIR = Path(__file__).resolve().parent
GATES = [
    ("开工准入", "check_ready.py"),
    ("契约完整性", "check_contract.py"),
    ("路径白名单", "check_paths.py"),
    ("四联追溯", "check_trace.py"),
]


def main():
    if len(sys.argv) != 2:
        print("[ERR] 用法: python run_all.py <task-id>")
        return 2

    task_id = sys.argv[1]
    results = []
    for label, script in GATES:
        print(f"\n{'=' * 56}\n门禁：{label}\n{'=' * 56}")
        result = subprocess.run(
            [sys.executable, str(GATES_DIR / script), task_id],
            cwd=GATES_DIR.parent.parent,
        )
        results.append((label, result.returncode))

    print(f"\n{'=' * 56}\n汇总\n{'=' * 56}")
    for label, code in results:
        status = "PASS" if code == 0 else ("FAIL" if code == 1 else "ERR")
        print(f"  {label}: {status}")

    if any(code != 0 for _, code in results):
        print("\n[FAIL] 存在未通过门禁 —— Opus 不得放行，打回对应阶段")
        exit_code = 1
    else:
        print("\n[PASS] 全部门禁通过 —— 可进入终审放行")
        exit_code = 0

    # 看板自动重生成（防御约定：生成器故障只 WARN，不影响门禁判定）
    try:
        result = subprocess.run(
            [sys.executable, str(GATES_DIR / "gen_dashboard.py")],
            cwd=GATES_DIR.parent.parent, timeout=120,
        )
        if result.returncode == 1:
            print("[WARN] 看板已生成，但含数据异常/未声明块，见 dashboard.html 中的 ⚠ 标注")
        elif result.returncode != 0:
            print("[WARN] 看板生成失败（不影响上述门禁判定）")
    except Exception as exc:  # noqa: BLE001
        print(f"[WARN] 看板生成异常（不影响门禁判定）: {exc}")

    return exit_code


if __name__ == "__main__":
    sys.exit(main())

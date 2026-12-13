#!/usr/bin/env python3
"""门禁 3/3：四联追溯校验。检查 commit ↔ 任务 ↔ 用例 ↔ 截图 是否齐全。

角色裁剪：project.json 中 roles.luna=false 时（无前端/无 UI 的项目），
截图取证不是必选项，缺截图由 FAIL 降为 WARN，避免角色裁剪后门禁永远红。
用法: python .ai-collab/gates/check_trace.py <task-id>
退出码: 0=PASS  1=FAIL  2=参数/环境错误
"""
import json
import sys
from pathlib import Path

PROJECT_ROOT = Path(__file__).resolve().parents[2]
TASKS_DIR = PROJECT_ROOT / ".ai-collab" / "tasks"
PROJECT_CFG = PROJECT_ROOT / ".ai-collab" / "project.json"
IMAGE_SUFFIXES = {".png", ".jpg", ".jpeg", ".webp"}


def luna_enabled():
    """缺省视为启用；只有显式 false 才跳过（裁剪是显式决定，不是默认行为）。"""
    try:
        cfg = json.loads(PROJECT_CFG.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError):
        return True
    return bool(cfg.get("roles", {}).get("luna", True))


def main():
    if len(sys.argv) != 2:
        print("[ERR] 用法: python check_trace.py <task-id>")
        return 2

    task_id = sys.argv[1]
    task_dir = TASKS_DIR / task_id
    trace_path = task_dir / "trace.json"
    if not trace_path.exists():
        print(f"[FAIL] 缺少 trace.json: {trace_path}")
        return 1

    try:
        trace = json.loads(trace_path.read_text(encoding="utf-8"))
    except json.JSONDecodeError as exc:
        print(f"[FAIL] trace.json 解析失败: {exc}")
        return 1

    print(f"[INFO] 四联追溯: {task_id}")
    failed = False
    warned = 0
    luna_on = luna_enabled()

    for field in ("task_card", "acceptance", "test_report"):
        rel = trace.get(field, "")
        if not rel:
            print(f"  [FAIL] trace.json 缺少字段 {field}")
            failed = True
        elif not (task_dir / rel).exists():
            print(f"  [FAIL] {field} 指向的文件不存在: {rel}")
            failed = True
        else:
            print(f"  [OK]   {field}: {rel}")

    shots = trace.get("screenshots", [])
    if not shots:
        if luna_on:
            print("  [FAIL] 无任何走查截图/记录")
            failed = True
        else:
            print("  [WARN] 项目未启用 Luna 角色（roles.luna=false），截图取证跳过")
            warned += 1
    else:
        for shot in shots:
            rel = shot.get("path", "") if isinstance(shot, dict) else str(shot)
            scene = shot.get("scenario", "") if isinstance(shot, dict) else ""
            if not rel or not (task_dir / rel).exists():
                print(f"  [FAIL] 截图记录不存在: {rel}")
                failed = True
                continue
            suffix = Path(rel).suffix.lower()
            if suffix not in IMAGE_SUFFIXES:
                print(f"  [WARN] 截图为占位记录（非图片）: {rel} —— 走查后需替换为真实证据")
                warned += 1
            else:
                print(f"  [OK]   截图: {rel}" + (f" [{scene}]" if scene else ""))

    commit = trace.get("commit", "")
    if not commit:
        print("  [WARN] commit 尚未填写 —— 提交后回填 trace.json")
        warned += 1
    else:
        print(f"  [OK]   commit: {commit}")

    print(f"[INFO] 汇总: WARN={warned} FAIL={'是' if failed else '0'}")
    if failed:
        print("[FAIL] 追溯校验未通过 —— 不得终审放行")
        return 1
    print("[PASS] 追溯校验通过（含 WARN 需人工确认）")
    return 0


if __name__ == "__main__":
    sys.exit(main())

#!/usr/bin/env python3
"""门禁 2/3：路径白名单校验。检查工作区改动是否越出 allowed_paths。

白名单与项目名来自 .ai-collab/contracts/path-whitelist.json 与 .ai-collab/project.json。
用法: python .ai-collab/gates/check_paths.py [task-id]
  task-id 可选：给定时额外校验改动是否都在任务卡 allowed_paths 内
退出码: 0=PASS  1=FAIL  2=参数/环境错误
"""
import json
import re
import subprocess
import sys
from pathlib import Path


def glob_match(path, pattern):
    """支持 **/ 匹配零层或多层目录，避免 src/views/**/*.vue 漏掉单层路径。"""
    regex = (
        re.escape(pattern)
        .replace(r"\*\*/", r"(?:.*/)?")
        .replace(r"\*\*", r".*")
        .replace(r"\*", r"[^/]*")
    )
    return re.fullmatch(regex, path) is not None

PROJECT_ROOT = Path(__file__).resolve().parents[2]
CONFIG = PROJECT_ROOT / ".ai-collab" / "contracts" / "path-whitelist.json"
PROJECT_CFG = PROJECT_ROOT / ".ai-collab" / "project.json"
# 脚手架自身产物：不属于任何单个任务，免于任务级 allowed_paths 校验
SCAFFOLD_FILES = {"CLAUDE.md", "CLAUDE.ai-collab.md"}


def read_json(path):
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError):
        return {}


def project_label():
    """项目名统一取 project.json；白名单的 project 字段作兜底。"""
    name = read_json(PROJECT_CFG).get("name") or read_json(CONFIG).get("project")
    return name or "当前项目"


def git_changes():
    """扫描工作区改动。大仓库只取 diff 与未跟踪文件，并加超时防卡死。"""
    # core.quotepath=off：非 ASCII 文件名（中文文档等）不转八进制引号串，否则白名单 glob 匹配不上（误报 FAIL）
    commands = [
        ["git", "-c", "core.quotepath=off", "diff", "--name-only", "HEAD"],
        ["git", "-c", "core.quotepath=off", "diff", "--cached", "--name-only", "HEAD"],
        ["git", "-c", "core.quotepath=off", "ls-files", "--others", "--exclude-standard"],
    ]
    changes = set()
    for cmd in commands:
        try:
            result = subprocess.run(
                cmd, cwd=PROJECT_ROOT, capture_output=True, timeout=30,
                encoding="utf-8", errors="replace",
            )
        except subprocess.TimeoutExpired:
            print(f"  [WARN] git 命令超时，跳过: {' '.join(cmd[:3])}")
            continue
        if result.returncode != 0:
            continue
        for line in result.stdout.splitlines():
            path = line.strip()
            if path:
                changes.add(path.replace("\\", "/"))
    return sorted(changes)


def task_allowed_paths(task_id):
    if not task_id:
        return None
    task_md = PROJECT_ROOT / ".ai-collab" / "tasks" / task_id / "task.md"
    if not task_md.exists():
        return None
    # 逐行解析代码块，避免 re.S + 贪婪量词在长文档上灾难性回溯
    paths = []
    in_section = False
    in_block = False
    for line in task_md.read_text(encoding="utf-8", errors="replace").splitlines():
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
    return paths or None


def first_match(path, patterns):
    return next((p for p in patterns if glob_match(path, p)), None)


def main():
    task_id = sys.argv[1] if len(sys.argv) > 1 else None
    if not CONFIG.exists():
        print(f"[ERR] 白名单配置不存在: {CONFIG}")
        return 2

    cfg = read_json(CONFIG)
    deny = cfg.get("deny", [])
    allow = cfg.get("allow", [])
    deny_reason = cfg.get("deny_reason", {})
    task_paths = task_allowed_paths(task_id)

    changes = git_changes()
    print(f"[INFO] 路径白名单校验: {project_label()}（git 根）" + (f" / {task_id}" if task_id else ""))
    print(f"[INFO] 工作区改动 {len(changes)} 处")

    failed = False
    warned = 0
    passed = 0

    for raw in changes:
        # git diff / ls-files 均返回相对 git 根的路径，无需剥离前缀
        rel = raw

        # deny 例外：经人工确认的 deny 命中，按 WARN 放行并要求记入决策日志
        exc = next((e for e in cfg.get("exceptions", []) if e.get("path") == rel), None)
        if exc:
            print(f"  [WARN] {rel} -> deny 例外放行: {exc.get('reason', '无理由')}（{exc.get('task', '无任务')}）")
            warned += 1
            continue

        hit = first_match(rel, deny)
        if hit:
            reason = deny_reason.get(hit, "deny 列表命中")
            print(f"  [FAIL] {rel} -> deny [{hit}] {reason}")
            failed = True
            continue

        hit = first_match(rel, allow)
        if not hit:
            print(f"  [FAIL] {rel} -> 不在 allow 列表（白名单外）")
            failed = True
            continue

        if task_paths is not None and not rel.startswith(".ai-collab/") and rel not in SCAFFOLD_FILES:
            # .ai-collab 与项目入口文件是协作基础设施，不属于单个任务产物
            task_hit = any(glob_match(rel, p) for p in task_paths)
            if not task_hit:
                print(f"  [WARN] {rel} -> 不在本任务 allowed_paths（需 Opus 确认）")
                warned += 1
                continue

        print(f"  [OK]   {rel}")
        passed += 1

    print(f"[INFO] 汇总: OK={passed} WARN={warned} FAIL={'是' if failed else '0'}")
    if failed:
        print("[FAIL] 路径校验未通过 —— 越界改动需回退或记入 Opus 决策日志")
        return 1
    print("[PASS] 路径校验通过 —— 未发现越界改动")
    return 0


if __name__ == "__main__":
    sys.exit(main())

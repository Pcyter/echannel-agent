#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""电子渠道需求全流程交付物一致性校验器（通用版）。

按项目参数配置后，对交付目录下的文档做交叉校验：
功能点 ID 全集、接口覆盖、任务包与人日合计、周排期、必含/禁用口径。

用法示例：
  python3 verify_consistency.py --dir <交付目录> \
    --prefixes A:8,B:19,C:11,D:6,E:6,F:7,G:15,H:6,I:7 \
    --interfaces U:16,O:9 --tasks FE:15,BE:17 --days FE:26.55,BE:32.85 \
    --weeks 8 --stages S0,S1,S2,S3,S4,S5,S6 \
    --priority-counts P0:30,P2:4 \
    --must-have "13 张表,2027-01-22,59.4" \
    --must-not-have "AI Coding,提效率,v2.0"
"""
import argparse
import os
import re
import sys


def parse_kv(raw):
    """把 'A:8,B:19' 解析为 {'A': 8.0, 'B': 19.0}。"""
    out = {}
    if not raw:
        return out
    for part in raw.split(','):
        part = part.strip()
        if not part:
            continue
        if ':' not in part:
            raise ValueError('kv 格式错误（缺少冒号）: ' + part)
        key, val = part.split(':', 1)
        try:
            out[key.strip()] = float(val.strip())
        except ValueError:
            raise ValueError('kv 数值错误: ' + part)
    return out


def parse_list(raw):
    return [x.strip() for x in raw.split(',') if x.strip()] if raw else []


def find_doc(directory, keyword, exclude=None):
    """按文件名关键词定位交付文档，返回首个匹配路径。"""
    hits = []
    for name in sorted(os.listdir(directory)):
        if not name.endswith('.md'):
            continue
        if keyword not in name:
            continue
        if exclude and any(e in name for e in exclude):
            continue
        hits.append(os.path.join(directory, name))
    return hits[0] if hits else None


def doc_id_set(text, pattern):
    return set(re.findall(pattern, text, re.M))


def main():
    ap = argparse.ArgumentParser(description='交付物一致性校验器')
    ap.add_argument('--dir', required=True, help='交付物所在目录')
    ap.add_argument('--prefixes', default='', help='功能点前缀与数量，如 A:8,B:19')
    ap.add_argument('--interfaces', default='', help='接口前缀与数量，如 U:16,O:9')
    ap.add_argument('--tasks', default='', help='任务包前缀与数量，如 FE:15,BE:17')
    ap.add_argument('--days', default='', help='各端人日，如 FE:26.55,BE:32.85')
    ap.add_argument('--weeks', type=int, default=0, help='排期周数')
    ap.add_argument('--stages', default='', help='阶段列表，如 S0,S1,S2')
    ap.add_argument('--priority-counts', default='',
                    help='优先级计数断言，如 P0:30,P2:4（从功能矩阵合计行提取）')
    ap.add_argument('--must-have', default='', help='必须出现的口径，逗号分隔')
    ap.add_argument('--must-not-have', default='', help='禁止出现的口径，逗号分隔')
    ap.add_argument('--strict-docs', action='store_true', help='核心文档缺失时判失败')
    args = ap.parse_args()

    if not os.path.isdir(args.dir):
        print('目录不存在: ' + args.dir)
        sys.exit(2)

    paths = {
        '需求梳理': find_doc(args.dir, '需求梳理'),
        '功能矩阵': find_doc(args.dir, '功能矩阵'),
        '技术设计': find_doc(args.dir, '技术设计文档'),
        '测试用例': find_doc(args.dir, '测试用例', exclude=['功能穿测']),
        '上线验收': find_doc(args.dir, '上线验收文档'),
        '开发计划': find_doc(args.dir, '开发计划'),
    }
    texts = {}
    for key, path in paths.items():
        texts[key] = open(path, encoding='utf-8').read() if path else ''

    all_text = '\n'.join(texts.values())
    results = []

    def check(name, ok, detail):
        results.append((name, bool(ok), detail))

    # 0. 核心文档齐备
    for key, path in paths.items():
        check('文档存在: ' + key, path is not None, path or '未找到')
    if not args.strict_docs:
        # 非严格模式下缺失文档只提示，仍继续其余校验
        pass

    matrix = texts['功能矩阵']
    design = texts['技术设计']
    devplan = texts['开发计划']

    # 1. 功能点 ID 全集
    prefixes = parse_kv(args.prefixes)
    expected_ids = set()
    for prefix, count in prefixes.items():
        for i in range(1, int(count) + 1):
            expected_ids.add('%s%02d' % (prefix, i))
    if expected_ids:
        found = doc_id_set(matrix, r'^\|\s*([A-Z]\d{2})\s*\|')
        missing = sorted(expected_ids - found)
        check('功能点 ID 全集完整（%d 项）' % len(expected_ids),
              not missing, '缺失: %s' % (missing if missing else '无'))

    # 1b. 优先级计数（从功能矩阵"合计"行按列位提取：P0/P1/P2）
    priority_counts = parse_kv(args.priority_counts)
    if priority_counts:
        total_row = None
        for line in matrix.splitlines():
            if re.match(r'^\|\s*\*{0,2}合计\*{0,2}\s*\|', line):
                total_row = line
                break
        cells = ([c.strip().strip('*').strip() for c in total_row.strip('|').split('|')]
                 if total_row else [])
        # 合计行列位：0=分区 1=模块 2=功能点数 3=P0 4=P1 5=P2 6=来源
        col_idx = {'P0': 3, 'P1': 4, 'P2': 5}
        for prio, expected in priority_counts.items():
            idx = col_idx.get(prio.upper())
            actual = None
            if idx is not None and idx < len(cells):
                try:
                    actual = float(cells[idx])
                except ValueError:
                    actual = None
            check('优先级计数 %s=%d（功能矩阵合计行）' % (prio, expected),
                  actual is not None and abs(actual - expected) < 0.01,
                  '实际 %s' % (actual if actual is not None else '未提取到合计行'))

    # 2. 接口覆盖
    interfaces = parse_kv(args.interfaces)
    if interfaces:
        exp_if = set()
        for prefix, count in interfaces.items():
            for i in range(1, int(count) + 1):
                exp_if.add('%s%02d' % (prefix, i))
        found_if = doc_id_set(design, r'\b([UO]\d{2})\b')
        miss_if = sorted(exp_if - found_if)
        check('接口编号覆盖（%d 个）' % len(exp_if),
              not miss_if, '缺失: %s' % (miss_if if miss_if else '无'))

    # 3. 任务包存在
    tasks = parse_kv(args.tasks)
    if tasks:
        exp_tasks = set()
        for prefix, count in tasks.items():
            for i in range(1, int(count) + 1):
                exp_tasks.add('%s-%02d' % (prefix, i))
        found_tasks = doc_id_set(devplan, r'\b([A-Z]{2}-\d{2})\b')
        miss_tasks = sorted(exp_tasks - found_tasks)
        check('任务包完整（%d 个）' % len(exp_tasks),
              not miss_tasks, '缺失: %s' % (miss_tasks if miss_tasks else '无'))

    # 4. 人日合计（从开发计划任务表的第 4 列提取）
    days = parse_kv(args.days)
    for prefix, expected in days.items():
        total = 0.0
        count = 0
        for line in devplan.splitlines():
            if not re.match(r'^\|\s*' + re.escape(prefix) + r'-\d{2}\s*\|', line):
                continue
            cells = [c.strip() for c in line.strip('|').split('|')]
            for cell in cells:
                try:
                    val = float(cell)
                except ValueError:
                    continue
                if 0 < val < 100:
                    total += val
                    count += 1
                    break
        check('人日合计 %s=%.2f' % (prefix, expected),
              abs(total - expected) < 0.02, '实际 %.2f（%d 行）' % (total, count))

    # 5. 周排期
    if args.weeks:
        exp_weeks = {'W%d' % i for i in range(1, args.weeks + 1)}
        found_weeks = doc_id_set(devplan, r'\b(W\d{1,2})\b')
        miss_weeks = sorted(exp_weeks - found_weeks)
        check('周排期完整（W1~W%d）' % args.weeks,
              not miss_weeks, '缺失: %s' % (miss_weeks if miss_weeks else '无'))

    # 6. 阶段
    stages = parse_list(args.stages)
    if stages:
        miss_stages = [s for s in stages if not re.search(r'\b' + re.escape(s) + r'\b', devplan)]
        check('阶段完整（%s）' % ','.join(stages),
              not miss_stages, '缺失: %s' % (miss_stages if miss_stages else '无'))

    # 7. 必含口径
    for token in parse_list(args.must_have):
        hit = [k for k, v in texts.items() if token in v]
        check('必含口径: ' + token, bool(hit), ','.join(hit) if hit else '全部文档未出现')

    # 8. 禁用口径
    for token in parse_list(args.must_not_have):
        hit = [k for k, v in texts.items() if token in v]
        check('禁用口径: ' + token, not hit, ','.join(hit) if hit else '无残留')

    passed = sum(1 for _, ok, _ in results if ok)
    print('=' * 72)
    for name, ok, detail in results:
        print('[%s] %s: %s' % ('PASS' if ok else 'FAIL', name, detail))
    print('-' * 72)
    print('校验结果: %d/%d 通过' % (passed, len(results)))
    sys.exit(0 if passed == len(results) else 1)


if __name__ == '__main__':
    main()

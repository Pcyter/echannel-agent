#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""RDMP 容量模型：按需求规模/团队规模计算 QPS、DB 行数与容量、历史膨胀系数。

所有假设通过参数暴露并打印，便于复现。适用于内部需求管理平台，不含 H5 奖池/手账口径。

用法：
  python calc_capacity_rdmp.py --requirements 10000 --users 50 --daily-pv 500 \
    --peak-factor 8 --output capacity_result.json
"""
import argparse
import json


def main():
    ap = argparse.ArgumentParser(description='RDMP 容量模型计算器')
    ap.add_argument('--requirements', type=int, default=10000, help='需求总数')
    ap.add_argument('--users', type=int, default=50, help='平台活跃用户数')
    ap.add_argument('--daily-pv', type=int, default=500, help='日访问量(PV)')
    ap.add_argument('--req-per-pv', type=int, default=8, help='单次访问平均请求数')
    ap.add_argument('--peak-factor', type=float, default=8, help='峰值 QPS 相对日均倍数')
    ap.add_argument('--history-per-req', type=float, default=6, help='每条需求平均历史记录数')
    ap.add_argument('--comments-per-req', type=float, default=2, help='每条需求平均评论数')
    ap.add_argument('--projects', type=int, default=20, help='项目数')
    ap.add_argument('--dict-items', type=int, default=60, help='字典项总数')
    ap.add_argument('--db-row-kb', type=float, default=0.5, help='业务表单行 KB')
    ap.add_argument('--hist-row-kb', type=float, default=0.3, help='历史表单行 KB')
    ap.add_argument('--work-hours', type=int, default=8, help='有效工时小时数')
    ap.add_argument('--latency-target-ms', type=int, default=200, help='分页查询延迟目标 ms')
    ap.add_argument('--output', default='', help='结果 JSON 落盘路径')
    args = ap.parse_args()

    # 流量
    daily_req = args.daily_pv * args.req_per_pv
    avg_qps = daily_req / (args.work_hours * 3600)
    peak_qps = avg_qps * args.peak_factor
    design_qps = round(peak_qps * 2, 1)

    # 数据量
    history_rows = args.requirements * args.history_per_req
    comment_rows = args.requirements * args.comments_per_req
    business_rows = args.requirements + comment_rows + args.projects + args.dict_items
    db_rows = business_rows + history_rows
    business_mb = business_rows * args.db_row_kb / 1024
    history_mb = history_rows * args.hist_row_kb / 1024
    db_mb = business_mb + history_mb

    # 历史膨胀系数：历史表行数 / 业务表行数
    bloat = history_rows / business_rows if business_rows else 0

    # 单机判定：内部平台，峰值 QPS < 50 且 DB < 100MB 视为单机可承载
    single_ok = peak_qps < 50 and db_mb < 100
    latency_ok = args.latency_target_ms >= 200  # 有索引前提下目标 200ms

    result = {
        '负载假设': {
            '需求总数': args.requirements, '活跃用户': args.users, '日访问PV': args.daily_pv,
            '单访问请求数': args.req_per_pv, '峰值系数': args.peak_factor,
            '有效工时': args.work_hours,
        },
        '流量': {
            '日请求数': round(daily_req),
            '平均QPS': round(avg_qps, 3),
            '峰值QPS': round(peak_qps, 2),
            '设计目标QPS': design_qps,
            '单机可承载': single_ok,
        },
        '数据量': {
            '需求行数': args.requirements,
            '评论行数': round(comment_rows),
            '历史行数': round(history_rows),
            '业务表行数': round(business_rows),
            'DB总行数': round(db_rows),
            '业务表MB': round(business_mb, 1),
            '历史表MB': round(history_mb, 1),
            'DB总容量MB': round(db_mb, 1),
            '历史膨胀系数': round(bloat, 2),
        },
        '性能目标': {
            '分页延迟目标ms': args.latency_target_ms,
            '索引': 'idx_project_status/idx_status/idx_priority',
            '目标可达': latency_ok,
        },
    }

    print('=' * 72)
    print('负载假设: %d 需求 / %d 用户 / 日PV %d / 峰值系数 %s'
          % (args.requirements, args.users, args.daily_pv, args.peak_factor))
    print('-' * 72)
    for section, values in result.items():
        if section == '负载假设':
            continue
        print('[' + section + ']')
        for key, value in values.items():
            print('  %-20s %s' % (key + ':', value))
    print('=' * 72)

    if args.output:
        with open(args.output, 'w', encoding='utf-8') as fh:
            json.dump(result, fh, ensure_ascii=False, indent=2)
        print('结果已写入: ' + args.output)


if __name__ == '__main__':
    main()

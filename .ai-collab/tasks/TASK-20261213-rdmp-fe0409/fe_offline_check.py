"""S1/S5/S6 offline-resilience runtime check: backend 8084 down, page must render without crashing."""
import sys
from playwright.sync_api import sync_playwright

BASE = 'http://localhost:5173'
out = []

with sync_playwright() as p:
    browser = p.chromium.launch(headless=True)
    page = browser.new_page()
    console_errors = []
    page.on('console', lambda m: console_errors.append(m.text) if m.type == 'error' else None)
    page.on('pageerror', lambda e: console_errors.append(f'pageerror: {e}'))

    page.goto(BASE)
    page.wait_for_load_state('networkidle')

    # 对话视图默认
    out.append(('default-view-title', 'echannel-agent' in page.title() or page.locator('h1').count() >= 1))

    def click_tab(label):
        page.locator('button.topbar__view-btn', has_text=label).first.click()
        page.wait_for_timeout(4000)  # 等 API 失败回填
        page.wait_for_load_state('networkidle')

    # S1 需求视图：8 统计卡片 + 离线提示 + 表格 + 分页
    click_tab('需求')
    cards = page.locator('.stat-card').count()
    alert = page.locator('.rdmp-view__alert').count()
    table = page.locator('.rdmp-table').count()
    pager = page.locator('.pager .el-pagination').count()
    create_btn = page.locator('button', has_text='新建需求').count()
    out.append(('req: stat-cards=8', cards == 8))
    out.append(('req: offline-alert', alert >= 1))
    out.append(('req: table+pager+create', table == 1 and pager == 1 and create_btn >= 1))
    page.screenshot(path='E:/workspace/echannel-agent/.ai-collab/tasks/TASK-20261213-rdmp-fe0409/shot-requirements-offline.png', full_page=True)

    # S5 项目视图
    click_tab('项目')
    out.append(('proj: heading', page.locator('h2', has_text='项目管理').count() == 1))
    out.append(('proj: offline-alert', page.locator('.projects-view__alert').count() >= 1))
    page.screenshot(path='E:/workspace/echannel-agent/.ai-collab/tasks/TASK-20261213-rdmp-fe0409/shot-projects-offline.png', full_page=True)

    # S6 字典视图
    click_tab('字典')
    out.append(('dict: heading', page.locator('h2', has_text='字典管理').count() == 1))
    out.append(('dict: offline-alert', page.locator('.dicts-view__alert').count() >= 1))
    page.screenshot(path='E:/workspace/echannel-agent/.ai-collab/tasks/TASK-20261213-rdmp-fe0409/shot-dicts-offline.png', full_page=True)

    # 网关视图仍在
    click_tab('网关')
    out.append(('gateway: heading', page.locator('h2', has_text='网关管理').count() >= 1))

    out.append(('no-js-crash', '未捕获' not in ' '.join(console_errors) and all('pageerror' not in e for e in console_errors)))
    out.append(('console-errors', console_errors[:5]))
    browser.close()

ok = True
for name, val in out:
    print(('PASS' if val is True else 'INFO' if val is not False else 'FAIL'), name, '=', val if not isinstance(val, bool) else '')
    if val is False:
        ok = False
sys.exit(0 if ok else 1)

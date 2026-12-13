"""在线（8084 真实数据回路）验证：FE-04~09 关键交互。产物：shot-online-*.png"""
import sys
import time
from playwright.sync_api import sync_playwright

BASE = 'http://localhost:5173'
TS = str(int(time.time()))
results = []
errs = []


def check(name, cond):
    results.append((name, bool(cond)))
    print(('PASS ' if cond else 'FAIL '), name)


def wait_text_in(page, locator, text, timeout=8000):
    """轮询等待 locator 内出现 text"""
    deadline = time.time() + timeout / 1000
    while time.time() < deadline:
        try:
            if text in (locator.inner_text() or ''):
                return True
        except Exception:
            pass
        page.wait_for_timeout(250)
    return False


def last_message(page):
    msgs = page.locator('.el-message')
    n = msgs.count()
    return msgs.nth(n - 1).inner_text() if n > 0 else ''


def pick_select_option(page, select_el, option_text):
    """点开 el-select 并选择指定文案选项"""
    select_el.click(force=True)
    page.wait_for_timeout(400)
    page.locator('.el-select-dropdown:visible .el-select-dropdown__item', has_text=option_text).first.click(force=True)
    page.wait_for_timeout(400)


with sync_playwright() as p:
    browser = p.chromium.launch(headless=True)
    page = browser.new_page(viewport={'width': 1500, 'height': 950})
    page.on('pageerror', lambda e: errs.append(str(e)))

    page.goto(BASE)
    page.wait_for_load_state('networkidle')
    page.locator('button.topbar__view-btn', has_text='需求').first.click(force=True)
    page.wait_for_timeout(2500)

    # ---- S1a 列表加载 + 字典翻译 ----
    view = page.locator('.rdmp-view')
    check('在线: 无离线告警', page.locator('.rdmp-view__alert').count() == 0)
    rows = page.locator('.rdmp-table .el-table__body tr')
    check('在线: 列表有数据', wait_text_in(page, page.locator('.rdmp-table'), 'REQ-'))
    check('在线: 统计卡片有非零值', any(ch != '0' for ch in
          [page.locator('.stat-card__count').nth(i).inner_text() for i in range(8)]))
    body_text = page.locator('.rdmp-table').inner_text()
    check('在线: 状态翻译为中文', ('评审中' in body_text) or ('草稿' in body_text) or ('已关闭' in body_text))
    total_txt = page.locator('.pager .el-pagination__total').inner_text()
    print('INFO pager total =', total_txt)
    check('在线: 分页总数与后端一致(11)', '11' in total_txt)
    page.screenshot(path='shot-online-requirements.png', full_page=True)

    # ---- S1b 过滤（状态=已关闭（归档））----
    filters = page.locator('.filter-bar .el-select')
    pick_select_option(page, filters.nth(1), '已关闭（归档）')
    page.locator('.filter-bar button', has_text='查询').click(force=True)
    page.wait_for_timeout(1500)
    check('在线: 过滤后 total=3', '3' in page.locator('.pager .el-pagination__total').inner_text())
    # 重置
    page.locator('.filter-bar button', has_text='重置').click(force=True)
    page.wait_for_timeout(1500)
    check('在线: 重置后 total=11', '11' in page.locator('.pager .el-pagination__total').inner_text())

    # ---- S1c 分页（size=10 → 2 页）----
    page.locator('.pager .el-pagination .el-select').click(force=True)
    page.wait_for_timeout(300)
    page.locator('.el-select-dropdown:visible .el-select-dropdown__item', has_text='10/').first.click(force=True)
    page.wait_for_timeout(1200)
    page.locator('.pager .btn-next').click(force=True)
    page.wait_for_timeout(1200)
    check('在线: 翻页后仍显示需求行', page.locator('.rdmp-table .el-table__body tr').count() >= 1)
    page.locator('.pager .btn-prev').click(force=True)
    page.wait_for_timeout(1200)

    # ---- S1d 新建需求 ----
    page.locator('button', has_text='新建需求').first.click(force=True)
    page.wait_for_timeout(500)
    dlg = page.locator('.el-dialog', has_text='新建需求')
    pick_select_option(page, dlg.locator('.el-select').nth(0), 'RDMP_TEST_A')
    dlg.locator('input[placeholder*="一句话"]').fill(f'FE在线验证需求-{TS}')
    pick_select_option(page, dlg.locator('.el-select').nth(1), '功能')
    dlg.locator('input[placeholder*="审批人"]').fill('sol_fe')
    dlg.locator('.el-dialog__footer button', has_text='提交').first.click(force=True)
    page.wait_for_timeout(2000)
    check('在线: 新建成功提示', '已创建' in last_message(page) or 'REQ-' in last_message(page))
    if not ('已创建' in last_message(page) or 'REQ-' in last_message(page)):
        page.screenshot(path='shot-online-create-fail.png', full_page=True)
        print('DEBUG last_message=', last_message(page))
        print('DEBUG dlg visible=', dlg.count(), dlg.is_visible() if dlg.count() else None)
    check('在线: 新建弹层关闭', dlg.count() == 0 or not dlg.is_visible())

    # 关键词过滤定位新需求
    page.locator('.filter-bar input[placeholder*="关键词"]').fill(f'FE在线验证需求-{TS}')
    page.locator('.filter-bar button', has_text='查询').click(force=True)
    page.wait_for_timeout(1500)
    row = page.locator('.rdmp-table .el-table__body tr').first
    row_text = row.inner_text()
    check('在线: 新需求出现在列表(草稿)', ('草稿' in row_text) and (TS in row_text))
    page.screenshot(path='shot-online-created.png', full_page=True)

    # ---- S2 详情编辑 ----
    row.click(force=True)
    page.wait_for_timeout(2000)
    drawer = page.locator('.el-drawer')
    check('在线: 抽屉打开且显示编码', wait_text_in(page, drawer, 'REQ-2026'))
    check('在线: 抽屉状态标签中文', '草稿' in drawer.inner_text())
    # 切到匿名用户验证 approve/reject 显隐（DRAFT 本就没有 approve/reject，先记基线）
    acts = drawer.locator('.el-tab-pane', has_text='流转').locator('button')
    # 编辑字段
    detail_pane = page.locator('.el-drawer .el-tabs__content').first
    title_input = drawer.locator('input').first
    title_input.fill(f'FE在线验证需求-{TS}-改')
    drawer.locator('button', has_text='保存').click(force=True)
    page.wait_for_timeout(1500)
    check('在线: 保存成功提示', '已保存' in last_message(page))
    check('在线: 版本号递增(v2)', 'v2' in drawer.inner_text() or '保存（v2）' in drawer.inner_text())

    # ---- S3 流转显隐 + 提交 ----
    drawer.locator('.el-tabs__item', has_text='流转').click(force=True)
    page.wait_for_timeout(500)
    tpane = drawer.locator('.el-tab-pane').nth(1)
    # DRAFT: 提交评审 + 取消需求；无 通过/驳回
    btns = [b.inner_text() for b in tpane.locator('button').all()]
    print('INFO DRAFT buttons =', btns)
    check('在线: DRAFT 动作=提交评审+取消', ('提交评审' in ''.join(btns)) and ('取消需求' in ''.join(btns)))
    check('在线: DRAFT 无 approve/reject 按钮', ('通过' not in ''.join(btns)) and ('驳回' not in ''.join(btns)))
    tpane.locator('textarea').fill('在线验证：提交评审')
    tpane.locator('button', has_text='提交评审').click(force=True)
    page.wait_for_timeout(2000)
    check('在线: 流转成功提示', '提交评审 成功' in last_message(page))
    check('在线: 状态变为评审中', '评审中' in drawer.locator('.drawer__summary').inner_text())

    # 匿名用户（≠reviewer sol_fe）→ approve/reject 隐藏
    btns = [b.inner_text() for b in tpane.locator('button').all()]
    check('在线: 匿名用户看不到 通过/驳回', ('通过' not in ''.join(btns)) and ('驳回' not in ''.join(btns)))
    # 切换为 reviewer
    top = page.locator('.rdmp-view__user-input input')
    top.fill('sol_fe')
    page.locator('button', has_text='切换').first.click(force=True)
    page.wait_for_timeout(800)
    btns = [b.inner_text() for b in tpane.locator('button').all()]
    print('INFO REVIEWING(sol_fe) buttons =', btns)
    check('在线: 审批人可见 通过/驳回', ('通过' in ''.join(btns)) and ('驳回' in ''.join(btns)))
    page.screenshot(path='shot-online-transitions.png', full_page=True)
    tpane.locator('button', has_text='通过').click(force=True)
    page.wait_for_timeout(2000)
    check('在线: approve 成功', '通过 成功' in last_message(page))
    check('在线: 状态变为已验收', '已验收' in drawer.locator('.drawer__summary').inner_text())

    # ---- S4 评论 + 历史 ----
    drawer.locator('.el-tabs__item', has_text='评论').click(force=True)
    page.wait_for_timeout(500)
    cpane = drawer.locator('.el-tab-pane').nth(2)
    cpane.locator('textarea').fill('在线验证评论内容')
    cpane.locator('button', has_text='发表').click(force=True)
    page.wait_for_timeout(1500)
    check('在线: 评论发表并显示', '在线验证评论内容' in cpane.inner_text())
    check('在线: 评论作者=sol_fe', 'sol_fe' in cpane.inner_text())

    drawer.locator('.el-tabs__item', has_text='历史').click(force=True)
    page.wait_for_timeout(800)
    htext = drawer.locator('.el-tabs__content').inner_text()
    check('在线: 历史含创建/编辑/流转', ('创建' in htext) and ('编辑' in htext) and ('流转' in htext))
    check('在线: 历史枚举已翻译(草稿/评审中)', ('草稿' in htext) and ('评审中' in htext))
    page.screenshot(path='shot-online-history.png', full_page=True)
    page.keyboard.press('Escape')
    page.wait_for_timeout(500)

    # ---- S5 项目页 ----
    page.locator('button.topbar__view-btn', has_text='项目').first.click(force=True)
    page.wait_for_timeout(2000)
    pview = page.locator('.projects-view')
    check('在线: 项目列表含数据', 'PROJ' in pview.locator('.el-table').inner_text())
    check('在线: 归档标签显示', '已归档' in pview.locator('.el-table').inner_text())
    # 创建 + 归档
    pview.locator('button', has_text='新建项目').first.click(force=True)
    page.wait_for_timeout(500)
    pdlg = page.locator('.el-dialog', has_text='新建项目')
    pdlg.locator('input').nth(0).fill(f'FE_PROJ_{TS[-6:]}')
    pdlg.locator('input').nth(1).fill(f'fe-online-{TS[-6:]}')
    pdlg.locator('.el-dialog__footer button', has_text='提交').first.click(force=True)
    page.wait_for_timeout(2000)
    check('在线: 项目创建成功', '已创建' in last_message(page))
    prow = page.locator('.projects-view .el-table__body tr', has_text=f'FE_PROJ_{TS[-6:]}')
    check('在线: 新项目在列表', prow.count() >= 1)
    # 归档确认
    prow.locator('button', has_text='归档').click(force=True)
    page.wait_for_timeout(500)
    page.locator('.el-message-box__btns button', has_text='归档').click(force=True)
    page.wait_for_timeout(2000)
    check('在线: 归档成功提示', '已归档' in last_message(page) or '归档' in last_message(page))
    check('在线: 行状态变为已归档', '已归档' in page.locator('.projects-view .el-table__body tr', has_text=f'FE_PROJ_{TS[-6:]}').inner_text())
    page.screenshot(path='shot-online-projects.png', full_page=True)

    # ---- S6 字典页 ----
    page.locator('button.topbar__view-btn', has_text='字典').first.click(force=True)
    page.wait_for_timeout(2000)
    dview = page.locator('.dicts-view')
    check('在线: 字典类型 tab 加载', dview.locator('.el-tabs__item').count() >= 3)
    check('在线: 字典项表格有数据', 'FEATURE' in dview.locator('.el-table').inner_text() or 'P0' in dview.locator('.el-table').inner_text())
    # 切到 REQ_PRIORITY tab
    dview.locator('.el-tabs__item', has_text='需求优先级').click(force=True)
    page.wait_for_timeout(1500)
    check('在线: 切类型后项表刷新', 'P0 紧急' in dview.locator('.el-table').inner_text())
    # 编辑：code 只读
    dview.locator('.el-table__body button', has_text='编辑').first.click(force=True)
    page.wait_for_timeout(500)
    edlg = page.locator('.el-dialog', has_text='编辑字典项')
    code_input = edlg.locator('.el-form-item', has_text='编码').locator('input')
    check('在线: 编辑时 code 只读', code_input.is_disabled())
    edlg.locator('button', has_text='取消').click(force=True)
    page.wait_for_timeout(400)
    # 1009：删除被引用项（REQ_TYPE 的 FEATURE 被需求引用，后端应拒绝）
    dview.locator('.el-tabs__item', has_text='需求类型').click(force=True)
    page.wait_for_timeout(1500)
    page.locator('.dicts-view .el-table__body tr', has_text='FEATURE').locator('button', has_text='删除').click(force=True)
    page.wait_for_timeout(500)
    page.locator('.el-message-box__btns button', has_text='删除').click(force=True)
    page.wait_for_timeout(1500)
    check('在线: 1009 被引用拦截提示', '被引用' in last_message(page))
    check('在线: 被引用项仍存在', 'FEATURE' in dview.locator('.el-table').inner_text())
    page.screenshot(path='shot-online-dicts.png', full_page=True)

    check('在线: 全程零 pageerror', len(errs) == 0)
    if errs:
        print('INFO pageerrors:', errs[:3])
    browser.close()

fails = [n for n, ok in results if not ok]
print(f'\n== {len(results) - len(fails)}/{len(results)} PASS ==')
if fails:
    print('FAILED:', fails)
sys.exit(1 if fails else 0)

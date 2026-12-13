"""Debug: capture network requests/responses when loading the requirements view."""
from playwright.sync_api import sync_playwright

with sync_playwright() as p:
    browser = p.chromium.launch(headless=True)
    page = browser.new_page()
    page.on('request', lambda r: print('REQ ', r.method, r.url))
    def on_resp(r):
        try:
            body = ''
            if r.status >= 400:
                body = r.text()[:200]
            print('RESP', r.status, r.url, body)
        except Exception as e:
            print('RESP', r.status, r.url, 'body-err', e)
    page.on('response', on_resp)
    page.on('requestfailed', lambda r: print('FAIL', r.url, r.failure))
    page.goto('http://localhost:5173')
    page.wait_for_load_state('networkidle')
    page.locator('button.topbar__view-btn', has_text='需求').first.click()
    page.wait_for_timeout(2500)
    print('--- alert count:', page.locator('.rdmp-view__alert').count())
    browser.close()

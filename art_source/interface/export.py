"""Run from this directory with Python Playwright and Edge. Captures the SVG artboards."""
from pathlib import Path
from playwright.sync_api import sync_playwright
import sys

def render(browser, preview):
    w = 800 if preview else 1920
    h = w * 9 // 16
    page = browser.new_page(viewport={'width': w, 'height': h}, device_scale_factor=1 if preview else 2)
    errors = []
    page.on('pageerror',lambda e: errors.append(str(e)))
    page.on('requestfailed',lambda r: errors.append(r.url))
    page.goto(Path('index.html').resolve().as_uri())
    for n in range(1, 10):
        page.evaluate('n=>{location.hash=n;draw()}',str(n))
        page.wait_for_load_state('networkidle')
        page.evaluate("""async()=>{await document.fonts.ready;await Promise.all([...document.querySelectorAll('image')].map(el=>{
            let img=new Image();img.src=el.href.baseVal;return img.decode()
        }))}""")
        assert not errors, errors
        if preview:
            page.screenshot(path=f'preview{n}.jpg',quality=88)
        else:
            folder=Path(f'{n:02d}' if n<=8 else '07/prepare')
            folder.mkdir(exist_ok=True)
            page.screenshot(path=folder/'reference.jpg',quality=96)
    page.close()

if __name__ == '__main__':
    with sync_playwright() as pw:
        browser=pw.chromium.launch(channel='msedge',headless=True,args=['--allow-file-access-from-files'])
        render(browser,'--preview' in sys.argv)
        browser.close()

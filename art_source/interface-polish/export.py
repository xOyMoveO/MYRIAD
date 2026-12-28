"""Render local HTML boards. python export.py [--preview] with Playwright and Edge."""
from pathlib import Path
from playwright.sync_api import sync_playwright
import sys
base = Path(__file__).resolve().parent
preview = '--preview' in sys.argv
folder = base.parents[1]/'build/design' if preview else base
with sync_playwright() as pw:
    browser = pw.chromium.launch(channel='msedge',args=['--allow-file-access-from-files'],headless=True)
    page = browser.new_page(viewport={'width':1600,'height':900},device_scale_factor=.4 if preview else 2.4)
    errors = []
    page.on('pageerror',lambda e: errors.append(str(e)))
    page.on('requestfailed',lambda r: errors.append(r.url))
    for i in range(1,13):
        page.goto((base/'board.html').as_uri()+f'?board={i}#{i}')
        page.evaluate("async()=>{await document.fonts.ready;await Promise.all(Array.from(document.images,i=>i.decode()))}")
        page.wait_for_load_state('networkidle')
        assert not errors,errors
        bad=page.evaluate("""()=>Array.from(document.querySelectorAll('.panel,.row,.btn,footer')).filter(x=>x.scrollWidth>x.clientWidth+3 || x.scrollHeight>x.clientHeight+3).map(x=>[x.innerText.slice(0,15),x.scrollWidth-x.clientWidth,x.scrollHeight-x.clientHeight])""")
        print(i,bad)
        dest=folder/f'{i:02d}'/'reference.jpg'
        dest.parent.mkdir(parents=True,exist_ok=True)
        page.screenshot(path=str(dest),quality=90 if preview else 94)
    browser.close()

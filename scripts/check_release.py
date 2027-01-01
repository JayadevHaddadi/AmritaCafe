#!/usr/bin/env python3
"""Release gate: proves the Apps Script URLs going into the app are the right ones.

Build 80116-80119 shipped with the order script's URL in the GOOGLE_SCRIPT_MENU_URL
secret, so no tablet could download menus. Every build and test was green because
nothing ever called the URLs. This does, and any failure stops the release.

  check_release.py            check the live URLs in local.properties
  check_release.py --apk X    also check that the built APK X contains those URLs
  check_release.py --strict   also fail if a menu has a price that is not a number (daily check)

Read-only: only GET requests, so no orders are written. Sales data is never printed.
"""
import argparse
import csv
import io
import json
import re
import sys
import time
import urllib.parse
import urllib.request
import zipfile

ATTEMPTS = 4


def read_urls(path):
    urls = {}
    with open(path) as f:
        for line in f:
            m = re.match(r'google\.script\.(menu|order|update)\.url=(.*)', line.strip())
            if m:
                urls[m.group(1)] = m.group(2).strip().strip('"')
    return urls


def fetch(url, accept):
    """GET with retries (Apps Script has cold starts). accept(body) returns a value or raises."""
    for attempt in range(1, ATTEMPTS + 1):
        try:
            with urllib.request.urlopen(url, timeout=90) as r:
                return accept(r.read().decode('utf-8', 'replace'))
        except Exception as e:
            error = e
            if attempt < ATTEMPTS:
                time.sleep(5 * attempt)
    raise RuntimeError(f'{type(error).__name__}: {error}')


def menu_json(body):
    try:
        data = json.loads(body)
    except ValueError:
        raise ValueError('did not return JSON, so this is not the menu script') from None
    if data.get('status') != 'success':
        raise ValueError(f"menu script returned an error: {data.get('message')}")
    return data


def sheet_names(body):
    names = menu_json(body).get('sheetNames')
    if not names:
        raise ValueError('response has no sheetNames, so this is not the menu script')
    return names


def order_header(body):
    header = [c.strip() for c in next(csv.reader(io.StringIO(body)), [])]
    if 'TABLET' not in header or 'ORDER' not in header:
        raise ValueError('did not return the orders sheet, so this is not the order script')


def count_items(csv_text):
    """Same rules as readMenuFromText in MenuFileIO.kt. Returns (items, rows with a bad price)."""
    items, bad = 0, []
    for number, line in enumerate(csv_text.split('\n'), 1):
        columns = [c.strip() for c in line.split(',') if c.strip()]
        if len(columns) in (2, 3):
            try:
                float(columns[-1])
                items += 1
            except ValueError:
                bad.append(number)
    return items, bad


def check_menu(url, strict):
    names = fetch(url, sheet_names)
    total = 0
    bad_menus = []
    for name in names:
        query = '?sheetName=' + urllib.parse.quote_plus(name)
        data = fetch(url + query, menu_json).get('data', '')
        items, bad = count_items(data)
        total += items
        print(f'    {name}: {items} items')
        # Sheet contents can change at any time, so they only warn during a release.
        if bad:
            bad_menus.append(name)
            print(f'::warning::Menu "{name}" has a price that is not a number on row(s) {bad}')
    if total == 0:
        raise ValueError('no menu contains any items')
    if strict and bad_menus:
        raise ValueError(f"prices that are not numbers in: {', '.join(bad_menus)}")


def check_apk(path, urls):
    with zipfile.ZipFile(path) as z:
        dex = b''.join(z.read(n) for n in z.namelist() if n.endswith('.dex'))
    # The app builds its per-menu requests from this exact string.
    if (urls['menu'] + '?sheetName=').encode() not in dex:
        raise ValueError('the APK does not use the menu URL for menu downloads')
    for kind in ('order', 'update'):
        if urls[kind].encode() not in dex:
            raise ValueError(f'the APK does not contain the {kind} URL')


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--properties', default='local.properties')
    parser.add_argument('--apk')
    parser.add_argument('--strict', action='store_true')
    args = parser.parse_args()

    urls = read_urls(args.properties)
    missing = [k for k in ('menu', 'order', 'update') if not urls.get(k)]
    if missing:
        print(f"::error::No URL set for: {', '.join(missing)}")
        return 1

    def distinct():
        if len(set(urls.values())) != len(urls):
            raise ValueError('two of the menu/order/update URLs are the same')

    checks = [
        ('The three script URLs are different', distinct),
        ('Menu URL serves the menus (GOOGLE_SCRIPT_MENU_URL)', lambda: check_menu(urls['menu'], args.strict)),
        ('Order URL is the order script (GOOGLE_SCRIPT_ORDER_URL)',
         lambda: fetch(urls['order'] + '?menu=Sheet1', order_header)),
    ]
    if args.apk:
        checks.append(('APK contains these URLs', lambda: check_apk(args.apk, urls)))

    failed = False
    for title, check in checks:
        try:
            check()
            print(f'PASS  {title}')
        except Exception as e:
            failed = True
            print(f'FAIL  {title}\n::error::{title}: {e}')
    return 1 if failed else 0


if __name__ == '__main__':
    sys.exit(main())

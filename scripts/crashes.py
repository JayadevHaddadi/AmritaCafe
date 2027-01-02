#!/usr/bin/env python3
"""Lists the crash and problem reports the tablets sent to the "Crash Logs" sheet, grouped by cause.

  crashes.py               all reports
  crashes.py --since 80121 only reports from app build 80121 or newer
  crashes.py --full        also print one full report per cause

Read-only. Reports sent by builds before 80122 may show "#ERROR!" in the sheet; running
recoverCrashLogs() once in the order Apps Script copies their text to column F, which is used here.
"""
import argparse
import collections
import re
import urllib.request


def order_url():
    with open('scripts/write_script_urls.sh') as f:
        return re.search(r'SECRET_ORDER_URL:-([^}]+)', f.read()).group(1)


def fetch_rows():
    """Returns (tablet, build, device, text) per row. The order script doesn't escape quotes inside
    reports, so a CSV parser loses track; every row does start with a date, though."""
    with urllib.request.urlopen(order_url() + '?menu=Crash%20Logs', timeout=180) as r:
        text = r.read().decode('utf-8', 'replace').replace('\r\n', '\n')
    start = re.compile(r'^\w{3} \w{3} \d\d \d{4} [^,\n]*,([^,\n]*),([^,\n]*),("[^"\n]*"|[^,\n]*),?', re.M)
    found = list(start.finditer(text))
    for i, m in enumerate(found):
        end = found[i + 1].start() if i + 1 < len(found) else len(text)
        build = re.search(r'\((\d+)\)', m.group(2))
        yield m.group(1), int(build.group(1)) if build else 0, m.group(3), text[m.end():end]


def split_reports(text):
    """One row can hold several reports. Returns (time, build, cause, report) for each."""
    for report in re.split(r'={20,}', text):
        cause = re.search(r'EXCEPTION: (.*)', report)
        if not cause:
            continue
        time = re.search(r'TIME: (.*)', report)
        build = re.search(r'APP VERSION: .*?\((\d+)\)', report)
        # The first line of our own code says more about the cause than the message alone.
        ours = re.search(r'at (edu\.amrita\.[^\n]*)', report)
        key = (re.findall(r'Caused by: (.*)', report) or [cause.group(1)])[-1][:250] + (f'\n      at {ours.group(1)}' if ours else '')
        yield time.group(1) if time else '', int(build.group(1)) if build else 0, key, report.strip()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--since', type=int, default=0)
    parser.add_argument('--full', action='store_true')
    args = parser.parse_args()

    groups = collections.defaultdict(dict)
    unreadable = collections.Counter()
    for tablet, build, device, text in fetch_rows():
        if 'robolectric' in device:
            continue
        if 'EXCEPTION:' not in text:
            if build >= args.since:
                unreadable[(build, tablet)] += 1
            continue
        for time, report_build, cause, report in split_reports(text):
            if report_build >= args.since:
                groups[cause][(tablet, time)] = (report_build, report)  # repeated uploads count once

    for cause, reports in sorted(groups.items(), key=lambda g: -len(g[1])):
        handled = all('HANDLED' in r for _, r in reports.values())
        print(f"\n{len(reports)}x {'(app kept running) ' if handled else 'CRASH '}{cause}")
        print('      tablets:', dict(collections.Counter(t for t, _ in reports)))
        print('      builds: ', dict(sorted(collections.Counter(b for b, _ in reports.values()).items())))
        print('      last:   ', max(t for _, t in reports))
        if args.full:
            print('\n' + max(reports.items(), key=lambda r: r[0][1])[1][1])
    if not groups:
        print('No readable reports.')
    if unreadable:
        print('\nUnreadable (#ERROR!) rows by build and tablet:')
        for (build, tablet), n in sorted(unreadable.items()):
            print(f'  {build} {tablet}: {n}')


if __name__ == '__main__':
    main()

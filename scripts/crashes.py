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
import csv
import io
import re
import urllib.request


def order_url():
    with open('scripts/write_script_urls.sh') as f:
        return re.search(r'SECRET_ORDER_URL:-([^}]+)', f.read()).group(1)


def fetch_rows():
    with urllib.request.urlopen(order_url() + '?menu=Crash%20Logs', timeout=180) as r:
        return list(csv.reader(io.StringIO(r.read().decode('utf-8', 'replace'))))[1:]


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
        key = cause.group(1)[:200] + (f'\n      at {ours.group(1)}' if ours else '')
        yield time.group(1) if time else '', int(build.group(1)) if build else 0, key, report.strip()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--since', type=int, default=0)
    parser.add_argument('--full', action='store_true')
    args = parser.parse_args()

    groups = collections.defaultdict(dict)
    unreadable = collections.Counter()
    for row in fetch_rows():
        row += [''] * (6 - len(row))
        tablet, build = row[1], int((re.findall(r'\((\d+)\)', row[2]) or [0])[0])
        if 'robolectric' in row[3]:
            continue
        text = next((t for t in (row[4], row[5]) if 'EXCEPTION:' in t), '')
        if not text:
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

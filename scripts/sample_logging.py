"""L08 helper. Select the logging mode manually and warm up the foreground app.
Repeat each mode/scenario three times. Perform the workload while sampling.
Example: python -B scripts/sample_logging.py off scroll 1 --serial SERIAL
For commits use --package com.firesahc.xposed.godmodepro if it renders the UI.
Frame stats are rolling samples. Capture commit latency, IPC, wakeups, main-thread
I/O and drops separately. This script cannot certify the 5% budget or injection.
"""
import argparse
import json
import math
from pathlib import Path
import re
import subprocess
import sys
import time

from verify import APP, HOST, WIN, require, run, sdk_path


def frames(dump):
    columns = {}
    window = ''
    for line in dump.splitlines():
        if line.startswith('Window:'):
            window = line.strip()
        cells = line.strip().rstrip(',').split(',')
        if cells[0] == 'Flags':
            columns = {name: i for i, name in enumerate(cells)}
        elif columns and cells[0] == '0':
            try:
                start = int(cells[columns['IntendedVsync']])
                end = int(cells[columns['FrameCompleted']])
            except (KeyError, IndexError, ValueError):
                continue
            if 0 < start < end < 2**63 - 1:
                yield window, start, end


def summarize(samples):
    durations = sorted((end - start) / 1e6 for _, start, end in samples)
    require(durations, 'No valid frames. Check foreground package and hardware rendering.')
    return {f'p{p}_ms': durations[math.ceil(len(durations) * p / 100) - 1] for p in (50, 95)}


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('mode', choices=['off', 'basic', 'detail'])
    parser.add_argument('scenario', choices=['scroll', 'commit'])
    parser.add_argument('round', type=int, choices=[1, 2, 3])
    parser.add_argument('--serial')
    parser.add_argument('--package', choices=[HOST, APP], default=HOST)
    parser.add_argument('--out', type=Path, default=Path('app/build/reports/logging'))
    args = parser.parse_args()
    binary = sdk_path() / 'platform-tools' / ('adb.exe' if WIN else 'adb')
    adb = [binary if binary.is_file() else 'adb']
    if args.serial:
        adb.extend(['-s', args.serial])

    def shell(*command):
        return run(*adb, 'shell', *command, timeout=15)

    def foreground():
        activities = shell('dumpsys', 'activity', 'activities')
        require(any('resumedactivity' in line.lower() and args.package + '/' in line
                    for line in activities.splitlines()), 'Expected package is not RESUMED')

    def memory():
        dump = shell('dumpsys', 'meminfo', args.package)
        match = re.search(r'TOTAL PSS:\s*(\d+)|^\s*TOTAL\s+(\d+)', dump, re.M)
        return int(match[1] or match[2]) if match else None

    def snapshot():
        return set(frames(shell('dumpsys', 'gfxinfo', args.package, 'framestats')))

    foreground()
    args.out.mkdir(parents=True, exist_ok=True)
    path = args.out / f'{args.mode}-{args.scenario}-{args.round}-{time.time_ns()}.json'
    data = dict(mode=args.mode, scenario=args.scenario, round=args.round, package=args.package,
                build=shell('getprop', 'ro.build.fingerprint'), pss_before_kb=memory())
    for package in (APP, HOST):
        info = shell('dumpsys', 'package', package)
        data[package] = re.findall(r'\bversion(?:Name|Code)=\S+', info)
    previous = snapshot()
    samples = set()
    print('Start workload now (60 seconds)', flush=True)
    start = time.monotonic()
    polls = 0
    while time.monotonic() - start < 60:
        time.sleep(min(0.5, max(0, 60 - (time.monotonic() - start))))
        samples.update(snapshot() - previous)
        polls += 1
    elapsed = time.monotonic() - start
    print('Stop workload', flush=True)
    foreground()
    stats = summarize(samples)
    data.update(seconds=elapsed, polls=polls, pss_after_kb=memory(), frame_count=len(samples),
                frame_time=stats, frames_ns=[(a, b) for _, a, b in sorted(samples)])
    path.write_text(json.dumps(data, indent=2), encoding='utf-8')
    print(path, stats)


if __name__ == '__main__':
    try:
        main()
    except (OSError, subprocess.SubprocessError) as error:
        sys.exit(str(error))

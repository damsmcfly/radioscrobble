#!/usr/bin/env python3
"""Tries every built-in stream URL; writes a Markdown report of the ones that keep failing.

Usage: station_health.py <stations/js/stations dir> <report.md>
Exit code 0 always; the report is empty when every stream works.
"""
import concurrent.futures
import os
import re
import sys
import time
import urllib.error
import urllib.request

TRIES = 3
WAIT_S = 20
TIMEOUT_S = 15
USER_AGENT = "Mozilla/5.0 (compatible; radioscrobble)"  # same as the app
KEY = re.compile(r'(\w+)\s*:\s*\{')
STREAM = re.compile(r'streamUrl\s*:\s*"([^"]+)"')


def stations(directory):
    """(file, station key, stream URL) for every streamUrl, keyed by the nearest object above it."""
    result = []
    for name in sorted(os.listdir(directory)):
        if not name.endswith(".js"):
            continue
        with open(os.path.join(directory, name), encoding="utf-8") as file:
            text = file.read()
        for match in STREAM.finditer(text):
            keys = [key for key in KEY.findall(text[:match.start()]) if key != "stationData"]
            result.append((name[:-3], keys[-1] if keys else name[:-3], match.group(1)))
    return result


def try_once(url):
    """None if audio (or a playlist) comes back, else a short reason."""
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Icy-MetaData": "0"})
    try:
        with urllib.request.urlopen(request, timeout=TIMEOUT_S) as response:
            return None if response.read(8192) else "empty answer"
    except urllib.error.HTTPError as error:
        return "HTTP %d" % error.code
    except Exception as error:  # timeouts, DNS, TLS, refused...
        return type(error).__name__ + (": " + str(error)[:80] if str(error) else "")


def check(station):
    reason = None
    for attempt in range(TRIES):
        reason = try_once(station[2])
        if reason is None:
            return station, None
        if attempt < TRIES - 1:
            time.sleep(WAIT_S)
    return station, reason


def main():
    all_stations = stations(sys.argv[1])
    with concurrent.futures.ThreadPoolExecutor(16) as pool:
        failures = [(station, reason) for station, reason in pool.map(check, all_stations) if reason]
    lines = []
    if failures:
        lines.append("%d of %d built-in streams failed %d tries, %d s apart (%s UTC).\n"
                     % (len(failures), len(all_stations), TRIES, WAIT_S, time.strftime("%Y-%m-%d %H:%M", time.gmtime())))
        lines.append("Checked from a GitHub server in the US: \"HTTP 401/403\" can mean the station blocks servers or other regions rather than being down. Try those on a phone before removing them.\n")
        lines.append("| File | Station | Problem | Stream |")
        lines.append("|---|---|---|---|")
        for (file, key, url), reason in sorted(failures):
            lines.append("| %s | %s | %s | %s |" % (file, key, reason.replace("|", "/"), url))
    with open(sys.argv[2], "w", encoding="utf-8") as report:
        report.write("\n".join(lines))
    print("%d stations, %d failing" % (len(all_stations), len(failures)))


if __name__ == "__main__":
    main()

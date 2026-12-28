#!/usr/bin/env python3
"""Tries every built-in stream URL; writes a Markdown report of the ones that keep failing.

Usage: station_health.py <stations/js dir> <report.md>
Only stations the app shows (top-level ids of stations.js) are checked.
Exit code 0 always; the report is empty when every stream works.
"""
import concurrent.futures
import os
import re
import sys
import time
import json
import urllib.error
import urllib.request

TRIES = 3
WAIT_S = 20
TIMEOUT_S = 15
USER_AGENT = "Mozilla/5.0 (compatible; radioscrobble)"  # same as the app
KEY = re.compile(r'(\w+)\s*:\s*\{')
STREAM = re.compile(r'streamUrl\s*:\s*"([^"]+)"')
INDEX_ID = re.compile(r'^  "?(\w+)"?\s*:\s*\{', re.MULTILINE)
# Refuse servers but play on a phone: not reported
PHONE_OK = {"cfrc", "ckuw"}


def stations(js_directory):
    """(file, station key, stream URL) for every streamUrl the app shows, keyed by the nearest object above it."""
    with open(os.path.join(js_directory, "stations.js"), encoding="utf-8") as file:
        shown = set(INDEX_ID.findall(file.read()))
    directory = os.path.join(js_directory, "stations")
    result = []
    for name in sorted(os.listdir(directory)):
        if not name.endswith(".js") or (name[:-3] not in shown) or (name[:-3] in PHONE_OK):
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
    with open(os.path.join(sys.argv[1], "..", "corrections.json"), encoding="utf-8") as file:
        hidden = set(json.load(file).get("hidden", []))
    with concurrent.futures.ThreadPoolExecutor(16) as pool:
        results = list(pool.map(check, all_stations))
    failures = [(station, reason) for station, reason in results if reason and station[0] not in hidden]
    # Hidden stations: only news if they work again
    back = [station for station, reason in results if (reason is None) and station[0] in hidden]
    lines = []
    if failures or back:
        lines.append("%d of %d built-in streams failed %d tries, %d s apart (%s UTC).\n"
                     % (len(failures), len(all_stations), TRIES, WAIT_S, time.strftime("%Y-%m-%d %H:%M", time.gmtime())))
        lines.append("Checked from a GitHub server in the US: \"HTTP 401/403\" can mean the station blocks servers or other regions rather than being down. Try those on a phone before removing them.\n")
        if failures:
            lines.append("| File | Station | Problem | Stream |")
            lines.append("|---|---|---|---|")
        for (file, key, url), reason in sorted(failures):
            lines.append("| %s | %s | %s | %s |" % (file, key, reason.replace("|", "/"), url))
    if back:
        lines.append("\nHidden in `app/src/main/assets/stations/corrections.json` but answering again (take them out of `hidden` to show them):\n")
        lines.extend("- %s: %s" % (key, url) for (file, key, url) in sorted(back))
    with open(sys.argv[2], "w", encoding="utf-8") as report:
        report.write("\n".join(lines))
    print("%d stations, %d failing" % (len(all_stations), len(failures)))


if __name__ == "__main__":
    main()

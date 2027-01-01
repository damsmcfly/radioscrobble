#!/usr/bin/env python3
"""Tries every built-in stream the app shows; writes a Markdown report of the ones that keep failing.

Usage: station_health.py <stations/js dir> <report.md> [previous report.md]
       station_health.py --try <url> [<url>...]   (one try each, results printed)
The previous report (if any) gives the date each station started failing.
Exit code 0 always; the report is empty when every stream works.
"""
import concurrent.futures
import json
import os
import re
import socket
import ssl
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

TRIES = 3
WAIT_S = 20
TIMEOUT_S = 15
# Playlist -> stream -> (HLS) segment
MAX_DEPTH = 3
USER_AGENT = "Mozilla/5.0 (compatible; radioscrobble)"  # same as the app
KEY = re.compile(r'"?(\w+)"?\s*:\s*\{')
STREAM = re.compile(r'streamUrl\s*:\s*"([^"]+)"')
INDEX_KEY = re.compile(r'^( +)"?(\w+)"?\s*:\s*\{', re.MULTILINE)
NAME = re.compile(r'stationName\s*:\s*"([^"]+)"')
STATE = re.compile(r"<!-- state (\{.*?\}) -->")
# Refuse servers but play on a phone: not checked
PHONE_OK = {"cfny": "102.1 The Edge", "cfrc": "CFRC", "ckuw": "CKUW"}
PLAYLIST_TYPES = ("mpegurl", "scpls", "x-mpegurl")
HTTP_REASONS = {
    400: "Request rejected (HTTP 400)",
    401: "Asks for a sign-in (HTTP 401): may only block servers",
    403: "Refused (HTTP 403): may only block servers or other countries",
    404: "Address not found (HTTP 404): stream moved or ended",
    410: "Gone (HTTP 410): stream ended",
    429: "Too many requests (HTTP 429)",
}


def shown(js_directory):
    """Stations the app shows: {(file, key): display name}. key is the file itself, or a station in a group file."""
    with open(os.path.join(js_directory, "stations.js"), encoding="utf-8") as file:
        text = file.read()
    result = {}
    group = None
    for match in INDEX_KEY.finditer(text):
        indent, key = len(match.group(1)), match.group(2)
        # Name right inside this object (before the next object starts)
        following = text[match.end():]
        next_key = INDEX_KEY.search(following)
        own = following[:next_key.start()] if next_key else following
        name = NAME.search(own)
        if indent == 2:
            group = key
            if name:
                result[(key, key)] = name.group(1)
        elif (indent == 4) and group and name:
            result[(group, key)] = name.group(1)
    return result


def stations(js_directory):
    """(file, key, display name, stream URL) for every stream the app shows."""
    names = shown(js_directory)
    files = {file for file, key in names}
    directory = os.path.join(js_directory, "stations")
    result = []
    for file_name in sorted(os.listdir(directory)):
        file = file_name[:-3]
        if not file_name.endswith(".js") or (file not in files) or (file in PHONE_OK):
            continue
        with open(os.path.join(directory, file_name), encoding="utf-8") as js:
            text = js.read()
        for match in STREAM.finditer(text):
            keys = [key for key in KEY.findall(text[:match.start()]) if key != "stationData"]
            # Single station: the file's own name. Group: the nearest station above the stream.
            key = file if (file, file) in names else (keys[-1] if keys else file)
            if (file, key) in names:
                result.append((file, key, names[(file, key)], match.group(1)))
    # Our corrections: replaced streams, stations missing from the index
    with open(os.path.join(js_directory, "..", "corrections.json"), encoding="utf-8") as file:
        corrections = json.load(file)
    fields = corrections.get("fields", {})
    result = [(file, key, name, fields.get(file if key == file else "%s.%s" % (file, key), {}).get("streamUrl", url))
              for file, key, name, url in result]
    for station_id, station in sorted(corrections.get("added", {}).items()):
        result.append((station_id, station_id, station["stationName"], station["streamUrl"]))
    return result


def explain(error):
    """Plain words for a connection error."""
    if isinstance(error, urllib.error.HTTPError):
        if error.code in HTTP_REASONS:
            return HTTP_REASONS[error.code]
        return ("Server error (HTTP %d)" if error.code >= 500 else "Refused (HTTP %d)") % error.code
    if isinstance(error, urllib.error.URLError):
        error = error.reason if isinstance(error.reason, BaseException) else error
    if isinstance(error, ssl.SSLCertVerificationError):
        message = (error.verify_message or str(error)).lower()
        if "hostname mismatch" in message or "doesn't match" in message:
            return "Certificate doesn't match the address"
        if "expired" in message:
            return "Certificate expired"
        if "self-signed" in message or "self signed" in message:
            return "Self-signed certificate"
        if "local issuer" in message:
            return "Certificate chain incomplete (server set up wrong)"
        return "Certificate not accepted: " + (error.verify_message or "")
    if isinstance(error, ssl.SSLError):
        return "Secure connection failed: " + (error.reason or str(error))
    if isinstance(error, (socket.timeout, TimeoutError)):
        return "No answer within %d s" % TIMEOUT_S
    if isinstance(error, ConnectionRefusedError):
        return "Connection refused: nothing answers at that address"
    if isinstance(error, ConnectionResetError):
        return "Connection cut by the server"
    if isinstance(error, socket.gaierror):
        return "Server name doesn't exist (DNS)"
    if isinstance(error, OSError) and "unreachable" in str(error).lower():
        return "Server unreachable"
    return "%s: %s" % (type(error).__name__, str(error)[:120])


def first_entry(url, content):
    """First stream listed in an M3U / HLS / PLS playlist, as an absolute URL."""
    text = content.decode("utf-8", "replace")
    for line in text.splitlines():
        line = line.strip()
        if text.lstrip().lower().startswith("[playlist]"):
            if re.match(r"file\d+=", line, re.IGNORECASE):
                return urllib.parse.urljoin(url, line.split("=", 1)[1].strip())
        elif line and not line.startswith("#"):
            return urllib.parse.urljoin(url, line)
    return None


def try_once(url, depth=0):
    """None if audio comes back (following playlists), else what went wrong."""
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Icy-MetaData": "0"})
    try:
        with urllib.request.urlopen(request, timeout=TIMEOUT_S) as response:
            content_type = (response.headers.get("Content-Type") or "").lower()
            content = response.read(16384)
            final_url = response.geturl()
    except Exception as error:  # HTTP errors, timeouts, DNS, certificates, refused...
        return explain(error)
    if not content:
        return "Empty answer"
    head = content.lstrip()[:200].lower()
    is_playlist = any(kind in content_type for kind in PLAYLIST_TYPES) or head.startswith(b"#extm3u") or \
        head.startswith(b"[playlist]") or urllib.parse.urlparse(final_url).path.lower().endswith((".m3u8", ".m3u", ".pls"))
    if is_playlist:
        entry = first_entry(final_url, content)
        if entry is None:
            return "Playlist is empty"
        if depth >= MAX_DEPTH:
            return None
        reason = try_once(entry, depth + 1)
        return None if reason is None else "Playlist answers, but its stream doesn't: " + reason
    if ("text/html" in content_type) or head.startswith((b"<!doctype html", b"<html")):
        return "Answers with a web page, not audio"
    return None


def check(station):
    reasons = []
    for attempt in range(TRIES):
        reason = try_once(station[3])
        if reason is None:
            return station, None
        if reason not in reasons:
            reasons.append(reason)
        if attempt < TRIES - 1:
            time.sleep(WAIT_S)
    return station, " / ".join(reasons)


def main():
    if sys.argv[1] == "--try":
        for url in sys.argv[2:]:
            print("%s\n    %s" % (url, try_once(url) or "OK: audio comes back"))
        return
    js_directory, report_path = sys.argv[1], sys.argv[2]
    previous = {}
    if (len(sys.argv) > 3) and os.path.exists(sys.argv[3]):
        with open(sys.argv[3], encoding="utf-8") as file:
            match = STATE.search(file.read())
            if match:
                previous = json.loads(match.group(1))
    with open(os.path.join(js_directory, "..", "corrections.json"), encoding="utf-8") as file:
        hidden = set(json.load(file).get("hidden", []))
    all_stations = stations(js_directory)
    with concurrent.futures.ThreadPoolExecutor(16) as pool:
        results = list(pool.map(check, all_stations))
    failures = [(station, reason) for station, reason in results if reason and station[0] not in hidden]
    # Hidden stations: only news if they work again
    back = [station for station, reason in results if (reason is None) and station[0] in hidden]
    today = time.strftime("%Y-%m-%d", time.gmtime())
    since = {"%s/%s" % (file, key): previous.get("%s/%s" % (file, key), today) for (file, key, name, url), reason in failures}
    shown_count = len([station for station in all_stations if station[0] not in hidden])
    lines = []
    if failures or back:
        lines.append("%d of the %d streams the app shows failed %d tries, %d s apart (%s UTC)."
                     % (len(failures), shown_count, TRIES, WAIT_S, time.strftime("%Y-%m-%d %H:%M", time.gmtime())))
        lines.append("")
        lines.append("Checked from a GitHub server in the US. Problems marked \"may only block\" can still play "
                     "on a phone or in the station's own country: try them before hiding them.")
        lines.append("")
        if failures:
            lines.append("| Station | Problem | Failing since | Stream |")
            lines.append("|---|---|---|---|")
            for (file, key, name, url), reason in sorted(failures, key=lambda failure: failure[0][2].lower()):
                label = "%s (`%s`)" % (name, file if key == file else "%s/%s" % (file, key))
                lines.append("| %s | %s | %s | `%s` |" % (label.replace("|", "/"), reason.replace("|", "/"),
                                                         since["%s/%s" % (file, key)], url))
        if back:
            lines.append("")
            lines.append("Hidden in `app/src/main/assets/stations/corrections.json` but working again "
                         "(take them out of `hidden` to show them):")
            lines.append("")
            lines.extend("- %s (`%s`): `%s`" % (name, file, url) for (file, key, name, url) in sorted(back))
        lines.append("")
        lines.append("Not checked: %s (refuse servers, but play on a phone)." % ", ".join(sorted(PHONE_OK.values())))
        lines.append("")
        lines.append("<!-- state %s -->" % json.dumps(since, sort_keys=True))
    with open(report_path, "w", encoding="utf-8") as report:
        report.write("\n".join(lines))
    print("%d streams checked, %d failing, %d hidden working again" % (len(all_stations), len(failures), len(back)))


if __name__ == "__main__":
    main()

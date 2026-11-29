"""Synced lyrics from LrcLib (free, no key) for the evaluation songs."""
import json, sys, urllib.parse, urllib.request
out, artist, title, duration = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4]
q = urllib.parse.urlencode({"artist_name": artist, "track_name": title})
req = urllib.request.Request("https://lrclib.net/api/search?" + q, headers={"User-Agent": "lyrenne-glyph-eval"})
res = json.load(urllib.request.urlopen(req, timeout=20))
synced = [r for r in res if r.get("syncedLyrics")]
synced.sort(key=lambda r: abs((r.get("duration") or 0) - float(duration)))
if not synced:
    print(out, "no synced lyrics"); sys.exit(0)
best = synced[0]
open(out, "w", encoding="utf-8").write(best["syncedLyrics"])
print(out, "from", best["artistName"], "-", best["trackName"], best["duration"], "s,", len(best["syncedLyrics"].splitlines()), "lines")

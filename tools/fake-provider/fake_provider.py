#!/usr/bin/env python3
"""A made-up Xtream Codes provider for testing Relay on an emulator. No real provider data.

Serves a generated library (channels, movies, series, guide, small images) and, if given an
MPEG-TS file, plays it as every live channel. Used by .github/bench.sh; also fine to run by hand:

    python3 tools/fake-provider/fake_provider.py --port 8099 --ts test.ts

Sign in from Relay with host http://<this machine>:8099, user "bench", password "bench".
"""
import argparse
import base64
import json
import random
import re
import struct
import threading
import time
import zlib
from pathlib import Path
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, unquote, urlparse

COUNTRIES = ["US", "UK", "IN", "BD", "CA", "ES", "FR", "DE", "PK", "AU"]
LANGS = ["EN", "HI", "BN", "TA", "ES", "FR", "DE", "UR"]
TOPICS = ["News", "Sports", "Movies", "Kids", "Music", "Entertainment", "Documentary", "Regional"]
GENRES = ["Action", "Comedy", "Drama", "Thriller", "Family", "Romance", "Horror", "Sci-Fi", "Animation", "Crime"]
WORDS = ("Silent River Golden Harbor Midnight Garden Broken Compass Winter Light Hidden Valley Red Horizon "
         "Paper Moon Electric Dreams Last Train Burning Sky Quiet Storm Iron Crown Lost Island Velvet Night "
         "Crimson Tide Distant Shore Falling Stars Wild Road Secret Orchard Glass City Northern Wind").split()
QUALITY = ["", " HD", " FHD", " 4K", " HEVC"]
STYLES = ["{c}: ", "{c}| ", "{c} - "]


def build(channels, movies, series, seed=7):
    rnd = random.Random(seed)
    live_cats, vod_cats, series_cats = [], [], []
    for i, c in enumerate(COUNTRIES):
        for j, t in enumerate(TOPICS):
            live_cats.append({"category_id": str(i * 10 + j + 1), "category_name": f"{c}| {t}"})
    for i, l in enumerate(LANGS):
        for j, g in enumerate(GENRES):
            vod_cats.append({"category_id": str(i * 100 + j + 1), "category_name": f"{l} MOVIES {g}"})
            series_cats.append({"category_id": str(i * 100 + j + 1), "category_name": f"{l} SERIES {g}"})

    live = []
    base = None
    for n in range(1, channels + 1):
        cat = rnd.choice(live_cats)
        country = cat["category_name"].split("|")[0]
        if base is not None and rnd.random() < 0.25:
            name = base  # another version of the same channel (HD, FHD, backup)
        else:
            base = f"{rnd.choice(STYLES).format(c=country)}{rnd.choice(WORDS)} {rnd.choice(WORDS)} {rnd.randint(1, 99)}"
            name = base
        live.append({
            "num": n, "name": name + rnd.choice(QUALITY), "stream_id": n, "stream_icon": f"@IMG@/img/logo/{n % 24}.png",
            "epg_channel_id": f"ch{n}", "category_id": cat["category_id"],
            "tv_archive": 1 if rnd.random() < 0.2 else 0, "tv_archive_duration": "3" if rnd.random() < 0.2 else "0",
        })

    vod = []
    for n in range(1, movies + 1):
        cat = rnd.choice(vod_cats)
        lang = cat["category_name"].split(" ")[0]
        year = rnd.randint(1985, 2026)
        vod.append({
            "name": f"{lang} - {rnd.choice(WORDS)} {rnd.choice(WORDS)} {n} ({year})", "stream_id": 100000 + n,
            "stream_icon": f"@IMG@/img/poster/{n % 24}.png", "rating": f"{rnd.uniform(3, 9):.1f}",
            "category_id": cat["category_id"], "container_extension": "mp4",
            "added": str(1_600_000_000 + rnd.randint(0, 150_000_000)), "tmdb": str(rnd.randint(1000, 999999)), "year": str(year),
        })

    ser = []
    for n in range(1, series + 1):
        cat = rnd.choice(series_cats)
        lang = cat["category_name"].split(" ")[0]
        year = rnd.randint(1995, 2026)
        ser.append({
            "name": f"{lang} - {rnd.choice(WORDS)} {rnd.choice(WORDS)} S{n} ({year})", "series_id": 200000 + n,
            "cover": f"@IMG@/img/poster/{n % 24}.png", "rating": f"{rnd.uniform(3, 9):.1f}",
            "category_id": cat["category_id"], "releaseDate": f"{year}-01-01",
            "last_modified": str(1_600_000_000 + rnd.randint(0, 150_000_000)), "tmdb": str(rnd.randint(1000, 999999)),
        })
    return {
        "get_live_categories": live_cats, "get_live_streams": live,
        "get_vod_categories": vod_cats, "get_vod_streams": vod,
        "get_series_categories": series_cats, "get_series": ser,
    }


def png(w, h, shade):
    rows = bytearray()
    for y in range(h):
        rows.append(0)
        for x in range(w):
            rows += bytes(((shade * 10 + y * 120 // h) % 256, (shade * 7 + x * 120 // w) % 256, (shade * 13) % 256))
    def chunk(tag, data):
        c = struct.pack(">I", len(data)) + tag + data
        return c + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0)) +
            chunk(b"IDAT", zlib.compress(bytes(rows), 6)) + chunk(b"IEND", b""))


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    data = {}
    blobs = {}
    ts_path = None
    freeze_connections = 0
    hls_dir = None
    ts_rate = 250_000  # bytes per second the stream is paced at

    def log_message(self, *a):
        pass

    def send_bytes(self, body, ctype):
        self.send_response(200)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        u = urlparse(self.path)
        q = {k: v[0] for k, v in parse_qs(u.query).items()}
        host = "http://" + self.headers.get("Host", "10.0.2.2:8099")
        try:
            if u.path == "/player_api.php":
                self.api(q, host)
            elif u.path.startswith("/img/"):
                kind, n = u.path.split("/")[2], int(u.path.split("/")[3].split(".")[0])
                key = (kind, n)
                if key not in self.blobs:
                    self.blobs[key] = png(128, 80, n) if kind == "logo" else png(300, 450, n)
                self.send_bytes(self.blobs[key], "image/png")
            elif self.hls_dir and u.path == "/live/bench/bench/1.ts":
                self.send_bytes((self.hls_dir / "index.m3u8").read_bytes(), "application/vnd.apple.mpegurl")
            elif self.hls_dir and u.path.startswith("/live/bench/bench/segment") and u.path.endswith(".ts"):
                segment = self.hls_dir / Path(u.path).name
                if segment.is_file():
                    self.send_bytes(segment.read_bytes(), "video/mp2t")
                else:
                    self.send_error(404)
            elif u.path == "/addon/manifest.json":
                # A made-up Stremio-style add-on for the Sources tests: one copy that plays, one that is gone.
                self.send_bytes(json.dumps({"id": "relay.fake", "name": "Fake add-on", "types": ["movie", "series"],
                                            "resources": ["stream"]}).encode(), "application/json")
            elif u.path.startswith("/addon/stream/"):
                streams = [
                    {"name": "[TB+] Fake 4K", "title": "Film.2160p.WEB-DL.HEVC.DDP5.1", "url": host + "/cdn/film.ts",
                     "behaviorHints": {"bingeGroup": "fake-4k"}},
                    {"name": "Broken 4K", "title": "Film.2160p.HDR.HEVC", "url": host + "/cdn/missing.ts"},
                ]
                self.send_bytes(json.dumps({"streams": streams}).encode(), "application/json")
            elif u.path == "/addon-gallery/manifest.json":
                # For the README screenshots: one add-on whose copies show every mark.
                self.send_bytes(json.dumps({"id": "relay.fake.gallery", "name": "Demo add-on", "types": ["movie", "series"],
                                            "resources": ["stream"]}).encode(), "application/json")
            elif u.path.startswith("/addon-gallery/stream/"):
                streams = [
                    {"name": "[TB+] Demo 4K DV", "title": "Film.2024.2160p.UHD.BluRay.REMUX.DV.HDR10.HEVC.TrueHD.7.1.Atmos-DEMO\n\U0001f4be 58.2 GB",
                     "url": host + "/cdn/film.ts?copy=1", "behaviorHints": {"bingeGroup": "demo-4k"}},
                    {"name": "[TB+] Demo 1080p", "title": "Film.2024.1080p.WEB-DL.DDP5.1.H264.ENG.HIN-DEMO\n\U0001f4be 4.8 GB",
                     "url": host + "/cdn/film.ts?copy=2"},
                    {"name": "\u23f3 [TB download] Demo 4K", "title": "Film.2024.2160p.WEB-DL.DV.HDR.HEVC.DDP5.1-DEMO\nUncached \u00b7 \U0001f4be 18.6 GB",
                     "url": host + "/cdn/film.ts?copy=3"},
                    {"name": "Demo 1080p", "title": "Film.2024.1080p.BluRay.x264.DTS-HD.MA.5.1-DEMO\n\U0001f4be 12.4 GB",
                     "url": host + "/cdn/film.ts?copy=4"},
                ]
                self.send_bytes(json.dumps({"streams": streams}).encode(), "application/json")
            elif u.path.startswith("/cinemeta/catalog/"):
                # A made-up title catalogue that knows every title in every year, so a title with no TMDB number
                # still gets an IMDb number (the real one is matched by exact title and year).
                parts = unquote(u.path).split("/")
                kind = parts[3] if len(parts) > 3 else "movie"
                words = parts[5].removeprefix("search=").removesuffix(".json") if len(parts) > 5 else ""
                metas = [{"id": "tt%d001" % y, "imdb_id": "tt%d001" % y, "type": kind, "name": words, "releaseInfo": str(y)}
                         for y in range(1950, 2031)]
                self.send_bytes(json.dumps({"metas": metas}).encode(), "application/json")
            elif u.path == "/addon-alt/manifest.json":
                # Second configuration sharing the exact same display name to cover Compose picker key uniqueness.
                self.send_bytes(json.dumps({"id": "relay.fake.alt", "name": "Fake add-on", "types": ["movie", "series"],
                                            "resources": ["stream"]}).encode(), "application/json")
            elif u.path.startswith("/addon-alt/stream/"):
                streams = [
                    {"name": "Fake Alt 4K", "title": "Film.2160p.BluRay.HEVC.Atmos", "url": host + "/cdn/alt-film.ts",
                     "behaviorHints": {"bingeGroup": "fake-alt-4k"}},
                ]
                self.send_bytes(json.dumps({"streams": streams}).encode(), "application/json")
            elif u.path == "/addon-subs/manifest.json":
                self.send_bytes(json.dumps({
                    "id": "dev.relay.fake.subs",
                    "name": "Fake Subtitles",
                    "version": "1.0.0",
                    "resources": ["subtitles"],
                    "types": ["movie", "series"],
                    "idPrefixes": ["tt"],
                }).encode(), "application/json")
            elif u.path.startswith("/addon-subs/subtitles/") and u.path.endswith(".json"):
                subtitles = [
                    {"id": "sub-en", "url": host + "/subs/en", "lang": "eng"},
                    {"id": "sub-hi", "url": host + "/subs/hi.vtt", "lang": "hin"},
                    {"id": "sub-broken", "url": host + "/subs/broken.srt", "lang": "fre"},
                ]
                self.send_bytes(json.dumps({"subtitles": subtitles}).encode(), "application/json")
            elif u.path == "/subs/en":
                srt = (
                    "1\n"
                    "00:00:01,000 --> 00:00:04,000\n"
                    "Hello world from fake SRT.\n\n"
                    "2\n"
                    "00:00:05,000 --> 00:00:08,000\n"
                    "Second cue in English.\n"
                )
                self.send_bytes(srt.encode("utf-8"), "application/x-subrip; charset=utf-8")
            elif u.path == "/subs/hi.vtt":
                vtt = (
                    "WEBVTT\n\n"
                    "00:00:01.000 --> 00:00:04.000\n"
                    "नमस्ते दुनिया\n"
                )
                self.send_bytes(vtt.encode("utf-8"), "text/vtt; charset=utf-8")
            elif self.hls_dir and u.path.startswith("/addon-hls/"):
                if self.headers.get("X-Relay-Auth") != "relay-secret-token":
                    return self.send_error(403)
                if u.path == "/addon-hls/master.m3u8":
                    body = b"#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-STREAM-INF:BANDWIDTH=800000\n/addon-hls/variant.m3u8\n"
                    self.send_bytes(body, "application/vnd.apple.mpegurl")
                elif u.path == "/addon-hls/variant.m3u8":
                    variant = re.sub(r"(?m)^(?=segment)", "/addon-hls/", (self.hls_dir / "index.m3u8").read_text())
                    self.send_bytes(variant.encode(), "application/vnd.apple.mpegurl")
                elif u.path.startswith("/addon-hls/segment") and u.path.endswith(".ts"):
                    segment = self.hls_dir / Path(u.path).name
                    if segment.is_file():
                        self.send_bytes(segment.read_bytes(), "video/mp2t")
                    else:
                        self.send_error(404)
                else:
                    self.send_error(404)
            elif u.path in ("/cdn/film.ts", "/cdn/alt-film.ts"):
                self.stream()
            elif u.path == "/test/reset-freeze":
                # Each device test that needs the freezing channel starts from its first (freezing) connection,
                # whatever ran before it against this provider.
                Handler.freeze_connections = 0
                self.send_bytes(b"ok", "text/plain")
            elif u.path == "/live/bench/bench/3.ts":
                # A channel that freezes: its first connection sends about 6 s of video, then goes silent with the
                # connection still open (as a stuck IPTV server does). Later connections play normally.
                Handler.freeze_connections += 1
                self.stream(stall_after=6.0 if Handler.freeze_connections == 1 else None)
            elif u.path.split("/")[1] in ("live", "movie", "series", "timeshift"):
                if self.headers.get("X-Relay-Auth"):
                    return self.send_error(403)
                self.stream()
            else:
                self.send_error(404)
        except (BrokenPipeError, ConnectionResetError):
            pass

    def api(self, q, host):
        action = q.get("action")
        if action is None:
            body = {"user_info": {"auth": 1, "status": "Active", "exp_date": "4102444800", "max_connections": "1", "active_cons": "0"},
                    "server_info": {"timezone": "UTC"}}
        elif action in self.data:
            text = json.dumps(self.data[action]).replace("@IMG@", host)
            return self.send_bytes(text.encode(), "application/json")
        elif action in ("get_short_epg", "get_simple_data_table"):
            now = int(time.time()) // 1800 * 1800
            n = 10 if action == "get_short_epg" else 48
            first = now - (0 if action == "get_short_epg" else 24 * 1800)
            sid = q.get("stream_id", "0")
            programmes = [(first + i * 1800, first + (i + 1) * 1800, f"Programme {sid}-{i}") for i in range(n)]
            if self.hls_dir and sid == "2" and action == "get_short_epg":
                boundary = int(time.time()) - 5
                programmes = [(boundary - 1800, boundary, "Earlier programme"),
                              (boundary, boundary + 1800, "Current programme")]
            body = {"epg_listings": [{
                "start_timestamp": str(start), "stop_timestamp": str(end),
                "title": base64.b64encode(title.encode()).decode(),
                "description": base64.b64encode(b"A made-up programme for testing.").decode(),
                "has_archive": 1,
            } for start, end, title in programmes]}
        elif action == "get_vod_info":
            body = {"info": {"plot": "A made-up film.", "genre": "Drama", "duration_secs": 5400, "rating": "7.0"},
                    "movie_data": {"container_extension": "mp4"}}
        elif action == "get_series_info":
            sid = int(q.get("series_id", "0"))
            body = {"info": {"plot": "A made-up series.", "genre": "Drama", "rating": "7.0"},
                    "episodes": {"1": [{"id": str(sid * 100 + e), "episode_num": e, "title": f"Episode {e}", "season": 1,
                                        "container_extension": "mp4", "info": {"duration_secs": 2700}} for e in range(1, 9)]}}
        else:
            body = []
        self.send_bytes(json.dumps(body).encode(), "application/json")

    def stream(self, stall_after=None):
        if not self.ts_path:
            return self.send_error(404)
        self.send_response(200)
        self.send_header("Content-Type", "video/mp2t")
        self.send_header("Connection", "close")
        self.end_headers()
        chunk = 188 * 400
        started = time.time()
        with open(self.ts_path, "rb") as f:
            while True:
                if stall_after is not None and time.time() - started > stall_after:
                    time.sleep(60)  # silent, connection open
                    break
                b = f.read(chunk)
                if not b:
                    break
                self.wfile.write(b)
                time.sleep(len(b) / self.ts_rate)
        self.close_connection = True


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=8099)
    ap.add_argument("--ts", help="MPEG-TS file played as every live channel")
    ap.add_argument("--hls-dir", type=Path, help="Serve this HLS fixture from live channel 1 with a .ts URL")
    ap.add_argument("--ts-rate", type=int, default=250_000, help="bytes per second to send the stream at")
    ap.add_argument("--channels", type=int, default=12_000)
    ap.add_argument("--movies", type=int, default=40_000)
    ap.add_argument("--series", type=int, default=8_000)
    a = ap.parse_args()
    Handler.data = build(a.channels, a.movies, a.series)
    Handler.ts_path = a.ts
    Handler.hls_dir = a.hls_dir
    Handler.ts_rate = a.ts_rate
    srv = ThreadingHTTPServer(("0.0.0.0", a.port), Handler)
    srv.daemon_threads = True
    print(f"Fake provider on port {a.port}: {a.channels} channels, {a.movies} movies, {a.series} series", flush=True)
    srv.serve_forever()


if __name__ == "__main__":
    main()

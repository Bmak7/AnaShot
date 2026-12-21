"""Local simulation of the two match feeds. Never uses a viewer account."""
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
import json
import sys
import time

from pilot import ROOT, FEED, URL, publish

ASSETS = ROOT / "app/src/lab/assets/match"
KICKOFF = int(time.time()) - 600
HOME, AWAY = {"name": "Atlas FC"}, {"name": "Harbour"}
dash = {}
sessions = set()
errors = []


class LocalFeed(SimpleHTTPRequestHandler):
    sequence_offset = 0
    def log_message(self, *_):
        pass

    def send(self, data, mime="application/json"):
        payload = json.dumps(data).encode() if mime == "application/json" else data
        self.send_response(200)
        self.send_header("Content-Type", mime)
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        try:
            self.wfile.write(payload)
        except (ConnectionResetError, BrokenPipeError):
            pass

    @staticmethod
    def stream(source):
        path = "test.mpd" if dash and source == "close" else "live.m3u8"
        return dict(url=f"{URL}/{source}/{path}", headers={"X-Test-Source": source})

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        if self.path == "/oscar/v3/resolve.php" and body == dict(t="channel", cid=19, k="watch", lid=3):
            return self.send(dict(data=self.stream("wide")))
        errors.append("unexpected resolve")
        self.send_error(400)

    def do_GET(self):
        path = self.path
        if path == "/yacine/events":
            return self.send(dict(data=[
                dict(id=2863227706, team_1=HOME, team_2=AWAY, champions="Coastal Cup",
                     start_time=KICKOFF, end_time=KICKOFF+7200),
                dict(id=2, team_1=AWAY, team_2=HOME, is_hide=1, status="live")
            ]))
        if path == "/yacine/categories":
            return self.send(dict(data=[dict(id=1, name="Sport")]))
        if path == "/yacine/categories/1/channels":
            return self.send(dict(data=[dict(id=3, title="Test Sport")]))
        if path in ("/yacine/event/2863227706", "/yacine/channel/3"):
            return self.send(dict(links=[dict(name="540p", **self.stream("close"))]))
        if path == "/oscar/v2/home.php?app_version=18":
            row = dict(id=7, home_team=HOME, away_team=AWAY, channel_name="Arena",
                       start_time=KICKOFF+120, league_name="Coastal Cup", home_goals=1, away_goals=0,
                       status="live", minute=10)
            return self.send(dict(data=dict(sections=[dict(section_type="today_matches", items=[row])])))
        if path == "/oscar/channels/?page=1&limit=200":
            return self.send(dict(data=[dict(name="ARENA", id=19)]))
        if path == "/oscar/v3/channels/show.php?id=19":
            return self.send(dict(data=dict(streams=[dict(id=2, locked=True), dict(id=3, quality="720p")])))
        if path.startswith(("/close/", "/wide/")):
            _, source, name = path.split("/")
            if self.headers.get("X-Test-Source") != source:
                errors.append("wrong stream header")
                return self.send_error(403)
            if source == "close" and name in dash:
                if name.startswith("chunk-"):
                    sessions.add("dash")
                return self.send(dash[name], "application/dash+xml" if name.endswith(".mpd") else "video/mp4")
            if name == "live.m3u8":
                first = int(time.monotonic() // 2) + self.sequence_offset
                lines = ["#EXTM3U", "#EXT-X-VERSION:3", "#EXT-X-TARGETDURATION:2",
                         f"#EXT-X-MEDIA-SEQUENCE:{first}", f"#EXT-X-DISCONTINUITY-SEQUENCE:{first//8}"]
                for n in range(first, first+6):
                    if n != first and n % 8 == 0:
                        lines.append("#EXT-X-DISCONTINUITY")
                    lines += ["#EXTINF:2.000,", f"{n}.ts"]
                return self.send(("\n".join(lines)+"\n").encode(), "application/vnd.apple.mpegurl")
            if name.endswith(".ts") and name[:-3].isdigit():
                sessions.add(source)
                return self.send((ASSETS / f"{source}{int(name[:-3])%8}.ts").read_bytes(), "video/mp2t")
        if path in ("/providers.json", "/Yacine.jar", "/Oscar.jar"):
            return super().do_GET()
        self.send_error(404)


def server():
    handler = partial(LocalFeed, directory=str(FEED))
    return ThreadingHTTPServer(("127.0.0.1", 18731), handler)


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("Usage: python3 tools/sample_feed.py REVISION")
    with server() as local:
        publish(int(sys.argv[1]), ["Yacine", "Oscar"])
        print("Local AnaShot test feeds ready at", URL, flush=True)
        try:
            local.serve_forever()
        except KeyboardInterrupt:
            pass

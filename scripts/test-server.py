"""Nodes and a subscription for testing the app, on this machine only.

    python scripts/test-server.py --sing-box path/to/sing-box [--many 2000]

Starts a real sing-box with one Shadowsocks inbound per test node, and serves a
subscription that lists them. From an Android emulator the host is 10.0.2.2:

    http://10.0.2.2:18080/sub          a few nodes, with a quota and an expiry
    http://10.0.2.2:18080/many         --many unreachable nodes, for list performance
    http://10.0.2.2:18080/traffic      40 seconds of changing download speed, for the chart
    http://10.0.2.2:18080/bulk         256 MB as fast as they go, for throughput
    http://10.0.2.2:18080/broken       HTTP 500, for a failed update

Everything listens on the loopback address. The log of the server names the
inbound of every connection, which shows the node the app really used.
"""

import argparse
import base64
import http.server
import json
import math
import pathlib
import subprocess
import tempfile
import time
import urllib.parse

NODES = [
    ("🇺🇸 US West 01", 18388),
    ("🇺🇸 US East 02", 18389),
    ("🇯🇵 JP Tokyo 03 · Premium IPLC with a rather long name", 18390),
    ("🇭🇰 香港 04", 18391),
    ("🇩🇪 Frankfurt 05", 18392),
]
OFFLINE = [("🇸🇬 Singapore 06 (offline)", 18999)]
METHOD = "2022-blake3-aes-128-gcm"


def link(host, port, password, name):
    user = base64.urlsafe_b64encode(f"{METHOD}:{password}".encode()).decode().rstrip("=")
    return f"ss://{user}@{host}:{port}#{urllib.parse.quote(name)}"


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--sing-box", required=True)
    parser.add_argument("--host", default="10.0.2.2", help="address the device reaches this machine at")
    parser.add_argument("--port", type=int, default=18080)
    parser.add_argument("--many", type=int, default=2000)
    # Loopback only, and fixed so an imported subscription survives a restart.
    parser.add_argument("--password", default=base64.b64encode(b"boxpilot-testing").decode())
    args = parser.parse_args()

    config = {
        "log": {"level": "info", "timestamp": True},
        "inbounds": [
            {
                "type": "shadowsocks",
                "tag": f"node-{port}",
                "listen": "127.0.0.1",
                "listen_port": port,
                "method": METHOD,
                "password": args.password,
            }
            for _, port in NODES
        ],
        # Many test machines have no IPv6; trying it first would cost each
        # request several seconds and look like a timeout in the app.
        "dns": {"servers": [{"type": "local", "tag": "local"}], "strategy": "ipv4_only"},
        "outbounds": [{"type": "direct"}],
        "route": {"default_domain_resolver": {"server": "local", "strategy": "ipv4_only"}},
    }
    few = "\n".join(link(args.host, port, args.password, name) for name, port in NODES + OFFLINE)
    regions = ["🇺🇸 US", "🇯🇵 JP", "🇭🇰 HK", "🇸🇬 SG", "🇩🇪 DE", "🇬🇧 UK", "🇫🇷 FR", "🇰🇷 KR"]
    many = "\n".join(
        link(args.host, 20000 + i, args.password, f"{regions[i % len(regions)]} {i + 1:04d}") for i in range(args.many)
    )

    class Handler(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            path = urllib.parse.urlparse(self.path).path
            if path == "/bulk":
                self.bulk()
                return
            if path == "/traffic":
                self.traffic()
                return
            if path not in ("/sub", "/many"):
                self.send_error(500)
                return
            body = base64.b64encode((few if path == "/sub" else many).encode())
            self.send_response(200)
            self.send_header("Content-Type", "text/plain; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            if path == "/sub":
                expire = int(time.time()) + 45 * 86400
                self.send_header(
                    "Subscription-Userinfo",
                    f"upload={12 * 2**30}; download={71 * 2**30}; total={200 * 2**30}; expire={expire}",
                )
                self.send_header("Profile-Title", "Test Provider")
                self.send_header("Profile-Update-Interval", "12")
            else:
                self.send_header("Profile-Title", "Many nodes")
            self.end_headers()
            self.wfile.write(body)

        def bulk(self):
            block = bytes(1 << 20)
            self.send_response(200)
            self.send_header("Content-Length", str(len(block) * 256))
            self.end_headers()
            for _ in range(256):
                self.wfile.write(block)

        def traffic(self):
            self.send_response(200)
            self.send_header("Content-Type", "application/octet-stream")
            self.end_headers()
            started = time.monotonic()
            while (elapsed := time.monotonic() - started) < 40:
                speed = 1.2e6 + 0.9e6 * math.sin(elapsed / 3) + 0.4e6 * math.sin(elapsed * 1.7)
                self.wfile.write(bytes(int(speed / 10)))
                time.sleep(0.1)

    with tempfile.TemporaryDirectory() as folder:
        path = pathlib.Path(folder) / "server.json"
        path.write_text(json.dumps(config), encoding="utf-8")
        core = subprocess.Popen([str(pathlib.Path(args.sing_box).resolve()), "run", "-c", str(path)])
        try:
            print(f"subscription: http://{args.host}:{args.port}/sub", flush=True)
            http.server.ThreadingHTTPServer(("127.0.0.1", args.port), Handler).serve_forever()
        finally:
            core.terminate()


if __name__ == "__main__":
    main()

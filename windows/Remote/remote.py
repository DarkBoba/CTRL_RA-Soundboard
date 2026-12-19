"""Optional, single-phone controller for Soundboard. Trusted private Wi-Fi only."""
import ipaddress
import json
from collections import deque
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import secrets
import socket
import threading
import time
import webbrowser

ROOT = Path(__file__).resolve().parent
NETWORKS = tuple(map(ipaddress.IPv4Network, ("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16")))


def private(ip):
    return any(ipaddress.IPv4Address(ip) in net for net in NETWORKS)


def matches(actual, expected):
    return (bool(expected) and isinstance(actual, str) and actual.isascii()
            and secrets.compare_digest(actual, expected))


class Session:
    def __init__(self):
        self.lock = threading.Lock()
        self.failures = deque()
        self.clear()

    def clear(self):
        self.host = self.phone = self.ip = self.code = self.check = None
        self.commands = []
        self.names = None
        self.host_until = self.phone_until = self.code_until = 0

    def expire(self, now):
        if (now >= self.host_until or (self.phone and now >= self.phone_until)
                or (not self.phone and now >= self.code_until)):
            self.clear()

    def dispatch(self, local, ip, req):
        with self.lock:
            now = time.monotonic()
            self.expire(now)
            op, key = req.get("op"), req.get("key")
            if local:
                if op == "enable":
                    if self.host:
                        return 409, {}
                    self.host = secrets.token_urlsafe(32)
                    self.host_until = now + 4
                    self.code = "%010d" % secrets.randbelow(10**10)
                    self.code_until = now + 180
                    return 200, dict(key=self.host, code=self.code)
                if not matches(key, self.host):
                    return 403, {}
                if op == "disable":
                    self.clear()
                    return 200, {}
                if op == "approve" and self.check and matches(req.get("check"), self.check):
                    names = req.get("names")
                    if not (isinstance(names, list) and len(names) <= 500
                            and all(isinstance(s, str) and len(s) <= 80 for s in names)):
                        return 400, {}
                    self.names, self.check = names, None
                    return 200, {}
                if op == "poll":
                    self.host_until = now + 4
                    cmds = [cmd for t, cmd in self.commands if now - t < 1.6]
                    self.commands.clear()
                    return 200, dict(ip=self.ip, check=self.check, commands=cmds)
                return 400, {}

            if op == "pair":
                while self.failures and now - self.failures[0] > 60:
                    self.failures.popleft()
                if len(self.failures) >= 5:
                    return 429, {}
                if not matches(req.get("code"), self.code):
                    self.failures.append(now)
                    return 403, {}
                self.code = None
                self.ip, self.phone = ip, secrets.token_urlsafe(32)
                self.phone_until = now + 12
                self.check = "%04d" % secrets.randbelow(10000)
                return 200, dict(key=self.phone, check=self.check)
            if ip != self.ip or not matches(key, self.phone):
                return 403, {}
            if op == "bye":
                self.clear()
                return 200, {}
            if op == "state":
                self.phone_until = now + 12
                return 200, dict(ready=self.names is not None, names=None if req.get("loaded") else self.names)
            if self.names is None:
                return 403, {}
            idx = req.get("index")
            if op == "halt":
                self.commands.clear()
                idx = None
            elif op not in ("play", "stop") or type(idx) is not int or not 0 <= idx < len(self.names):
                return 400, {}
            elif len(self.commands) >= 8:
                return 429, {}
            self.commands.append((now, [op, idx]))
            return 200, {}


class Server(ThreadingHTTPServer):
    allow_reuse_address = False

    def server_bind(self):
        if hasattr(socket, "SO_EXCLUSIVEADDRUSE"):
            self.socket.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
        # Bind a numeric local IP without reverse DNS lookups.
        self.socket.bind(self.server_address)
        self.server_address = self.socket.getsockname()
        self.authority = "%s:%d" % self.server_address

    def verify_request(self, request, client_address):
        return client_address[0] == "127.0.0.1" if self.local else private(client_address[0])

    def handle_error(self, request, client_address):
        pass  # No request or connection logs.


class Handler(BaseHTTPRequestHandler):
    timeout = 4

    def log_message(self, *args):
        pass

    def valid(self):
        return self.headers.get_all("Host") == [self.server.authority]

    def send(self, code, payload):
        page = isinstance(payload, bytes)
        body = payload if page else json.dumps(payload).encode()
        self.send_response(code)
        self.send_header("Content-Type", ("text/html" if page else "application/json") + "; charset=utf-8")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Referrer-Policy", "no-referrer")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Content-Security-Policy", "frame-ancestors 'none'; connect-src 'self'")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if not self.valid() or self.path != "/":
            return self.send(404, {})
        self.send(200, self.server.page)

    def do_POST(self):
        if (not self.valid() or self.path != "/api"
                or self.headers.get_all("Origin") != ["http://" + self.server.authority]
                or self.headers.get_all("Content-Type") != ["application/json"]
                or self.headers.get("Transfer-Encoding") is not None):
            return self.send(403, {})
        try:
            size = int(self.headers["Content-Length"])
            if not 0 < size <= (512000 if self.server.local else 512):
                return self.send(413, {})
            req = json.loads(self.rfile.read(size).decode())
            if not isinstance(req, dict):
                return self.send(400, {})
        except (ValueError, TypeError, RecursionError):
            return self.send(400, {})
        self.send(*self.server.session.dispatch(self.server.local, self.client_address[0], req))


def host_page(path, phone_url):
    page = path.read_text(encoding="utf-8")
    if "connect-src 'none'" not in page or "</body>" not in page:
        raise ValueError("Неподходящая версия Soundboard.html")
    script = (ROOT / "host.js").read_text(encoding="utf-8").replace("PHONE_URL", phone_url)
    page = page.replace("connect-src 'none'", "connect-src 'self'", 1)
    return page.replace("</body>", "<script>" + script + "</script></body>", 1).encode()


def main():
    print("Только доверенная частная сеть Wi-Fi. HTTP без шифрования. Не открывайте порты в интернет.")
    ip = str(ipaddress.IPv4Address(input("Введите IPv4 компьютера из ipconfig: ").strip()))
    if not private(ip):
        raise ValueError("Нужен частный IPv4 из диапазона 192.168.x.x, 10.x.x.x или 172.16–31.x.x")
    with Server(("127.0.0.1", 8765), Handler) as pc, Server((ip, 8766), Handler) as phone:
        pc.local, phone.local = True, False
        pc.session = phone.session = Session()
        url = "http://" + phone.authority + "/"
        pc.page = host_page(ROOT.parent / "Soundboard.html", url)
        phone.page = (ROOT / "phone.html").read_bytes()
        for server in (pc, phone):
            threading.Thread(target=server.serve_forever, daemon=True).start()
        print("ПК: http://127.0.0.1:8765/   Телефон:", url, "\nДля завершения нажмите Ctrl+C.")
        webbrowser.open("http://127.0.0.1:8765/")
        while True:
            time.sleep(1)
            with pc.session.lock:
                pc.session.expire(time.monotonic())


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        print("\nПульт выключен.")
    except (ValueError, OSError) as exc:
        print("Не удалось запустить пульт.", exc)

"""Optional loopback-only launch of the local soundboard. No directory listing or uploads."""
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
import sys,webbrowser,secrets
from pathlib import Path
page=Path(__file__).with_name('Soundboard.html')
key='/'+secrets.token_urlsafe(24)+'/Soundboard.html'
class Handler(BaseHTTPRequestHandler):
    def log_message(self,*args):pass
    def do_GET(self):
        if self.headers.get("Host")!=self.server.expected or self.path!=key:
            self.send_error(404)
            return
        with page.open('rb') as src:
            self.send_response(200)
            self.send_header('Content-Type','text/html; charset=utf-8')
            self.send_header('X-Content-Type-Options','nosniff')
            self.send_header('Referrer-Policy','no-referrer')
            self.send_header('Cache-Control','no-store')
            self.send_header('X-Frame-Options','DENY')
            self.send_header('Content-Length',str(page.stat().st_size))
            self.end_headers()
            try:
                while True:
                    data=src.read(262144)
                    if not data:break
                    self.wfile.write(data)
            except (ConnectionResetError,BrokenPipeError):
                pass
if __name__=='__main__':
    if not page.is_file():sys.exit('Extract the archive and keep Soundboard.html next to Local.py.')
    with ThreadingHTTPServer(('127.0.0.1',0),Handler) as server:
        server.expected='127.0.0.1:'+str(server.server_port)
        address='http://'+server.expected+key
        print(address,flush=True)
        print('CTRL_RA | Local only. Press Ctrl+C to stop the server. Close the browser tab to stop audio.',flush=True)
        if '--no-open' not in sys.argv:webbrowser.open(address)
        try:server.serve_forever()
        except KeyboardInterrupt:pass

#!/usr/bin/env python3
# Servidor estático local para o browser do app abrir a composição HyperFrames.
# Uso: python3 serve.py [porta]   (padrão 8787, bind 127.0.0.1)
# Serve a pasta atual (onde está template.html + gsap.min.js + recorder.js + scene.js).
import sys, os, http.server, socketserver

PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 8787


class Handler(http.server.SimpleHTTPRequestHandler):
    def end_headers(self):
        # Sem cache: cada render pega a composição mais recente.
        self.send_header("Cache-Control", "no-store")
        self.send_header("Access-Control-Allow-Origin", "*")
        super().end_headers()

    def log_message(self, *a):
        pass


os.chdir(os.environ.get("HF_DIR", "."))
with socketserver.TCPServer(("127.0.0.1", PORT), Handler) as httpd:
    print(f"HyperFrames serve: http://127.0.0.1:{PORT}/ (pasta {os.getcwd()})", flush=True)
    httpd.serve_forever()

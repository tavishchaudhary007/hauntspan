#!/usr/bin/env python3
"""
Local Ghost Doctor proxy - OPTIONAL DEV TOOL ONLY (Kiroween 2026).

The app no longer uses this: it talks HTTPS to the Cloudflare Worker (worker/ghost_doctor/worker.js).
This runs the original Python ghost doctor (lambda/ghost_doctor) on your PC, so you can try prompt
changes locally (POST to http://127.0.0.1:8080/ghost, for example with the JSON files in
worker/ghost_doctor/samples) before porting them to the Worker.

Usage:
  python tools/start_ghost_doctor_proxy.py --key YOUR_GEMINI_API_KEY
  # or set GEMINI_API_KEY in the environment or in local.properties
"""
import sys
import os
import json
import argparse
from http.server import ThreadingHTTPServer, BaseHTTPRequestHandler

# Add lambda/ghost_doctor to path to reuse the official Lambda handler
sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "lambda", "ghost_doctor"))
import index


class GhostDoctorHandler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.0"
    timeout = 60
    def do_OPTIONS(self):
        self.send_response(200)
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Methods", "POST, OPTIONS")
        self.send_header("Access-Control-Allow-Headers", "Content-Type")
        self.end_headers()

    def do_GET(self):
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Access-Control-Allow-Origin", "*")
        self.end_headers()
        self.wfile.write(json.dumps({"status": "ok", "service": "Ghost Doctor Proxy"}).encode())

    def do_POST(self):
        content_length = int(self.headers.get("Content-Length", 0))
        body = self.rfile.read(content_length).decode("utf-8") if content_length > 0 else "{}"

        event = {"body": body}
        result = index.handler(event, None)

        status_code = result.get("statusCode", 200)
        headers = result.get("headers", {"Content-Type": "application/json"})
        response_body = result.get("body", "{}")

        self.send_response(status_code)
        for k, v in headers.items():
            self.send_header(k, v)
        self.send_header("Access-Control-Allow-Origin", "*")
        self.end_headers()
        self.wfile.write(response_body.encode("utf-8"))

    def log_message(self, format, *args):
        print(f"[GhostDoctorProxy] {self.address_string()} - {format % args}", flush=True)


def load_key_from_local_properties() -> str:
    prop_path = os.path.join(os.path.dirname(__file__), "..", "local.properties")
    if os.path.exists(prop_path):
        with open(prop_path, "r", encoding="utf-8", errors="ignore") as f:
            for line in f:
                line = line.strip()
                if line.startswith("GEMINI_API_KEY="):
                    return line.split("=", 1)[1].strip()
    return ""


def main():
    parser = argparse.ArgumentParser(description="Hauntspan Ghost Doctor Proxy")
    parser.add_argument("--port", type=int, default=8080, help="Port to listen on (default: 8080)")
    parser.add_argument("--key", type=str, default="", help="Gemini API Key (or set GEMINI_API_KEY env var)")
    args = parser.parse_args()

    api_key = args.key or os.environ.get("GEMINI_API_KEY", "") or load_key_from_local_properties()
    if not api_key:
        print("\n⚠️ WARNING: GEMINI_API_KEY is not set!")
        print("To enable live Gemini AI generation, provide --key YOUR_KEY or set GEMINI_API_KEY.")
        print("Without a key, the proxy will return the built-in offline creepy fallback.\n")
    else:
        os.environ["GEMINI_API_KEY"] = api_key
        print("\n🔮 GEMINI_API_KEY detected. Ghost Doctor is ready to consult the spirits!")

    server_address = ("127.0.0.1", args.port)   # this PC only
    httpd = ThreadingHTTPServer(server_address, GhostDoctorHandler)
    print(f"👻 Ghost Doctor dev proxy running on http://127.0.0.1:{args.port}/ghost (local testing only)\n")

    try:
        httpd.serve_forever()
    except KeyboardInterrupt:
        print("\nGhost Doctor proxy stopped.")


if __name__ == "__main__":
    main()

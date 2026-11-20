#!/usr/bin/env python3
"""
Local Ghost Doctor Proxy Server (Kiroween 2026).
Forwards health summary JSON to Google Gemini API (gemini-2.0-flash / gemini-1.5-flash)
and returns creepy ghost-doctor narration for the Watch Age Android app.

Usage:
  python scripts/start_ghost_doctor_proxy.py --key YOUR_GEMINI_API_KEY
  # or set environment variable:
  # $env:GEMINI_API_KEY="YOUR_KEY"
  # python scripts/start_ghost_doctor_proxy.py

Connecting from phone:
  adb reverse tcp:8080 tcp:8080
"""
import sys
import os
import json
import argparse
from http.server import HTTPServer, BaseHTTPRequestHandler

# Add lambda/ghost_doctor to path to reuse the official Lambda handler
sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "lambda", "ghost_doctor"))
import index


class GhostDoctorHandler(BaseHTTPRequestHandler):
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
        print(f"[GhostDoctorProxy] {self.address_string()} - {args[0] % args[1:]}")


def main():
    parser = argparse.ArgumentParser(description="Watch Age Ghost Doctor Proxy")
    parser.add_argument("--port", type=int, default=8080, help="Port to listen on (default: 8080)")
    parser.add_argument("--key", type=str, default="", help="Gemini API Key (or set GEMINI_API_KEY env var)")
    args = parser.parse_args()

    api_key = args.key or os.environ.get("GEMINI_API_KEY", "")
    if not api_key:
        print("\n⚠️ WARNING: GEMINI_API_KEY is not set!")
        print("To enable live Gemini AI generation, provide --key YOUR_KEY or set GEMINI_API_KEY.")
        print("Without a key, the proxy will return the built-in offline creepy fallback.\n")
    else:
        os.environ["GEMINI_API_KEY"] = api_key
        print("\n🔮 GEMINI_API_KEY detected. Ghost Doctor is ready to consult the spirits!")

    server_address = ("", args.port)
    httpd = HTTPServer(server_address, GhostDoctorHandler)
    print(f"👻 Ghost Doctor Proxy running on http://127.0.0.1:{args.port}/ghost")
    print(f"👉 For USB testing on real Android phone, run:")
    print(f"   adb reverse tcp:{args.port} tcp:{args.port}\n")

    try:
        httpd.serve_forever()
    except KeyboardInterrupt:
        print("\nGhost Doctor proxy stopped.")


if __name__ == "__main__":
    main()

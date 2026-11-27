"""
Ghost Doctor Lambda — Kiroween 2026
Accepts POST { age, range, pace, perMetricYears, notableEvents }
Calls Gemini and returns { message: string } (≤ 300 words, creepy ghost-doctor style).
Gemini API key is ONLY in the Lambda environment variable GEMINI_API_KEY.
"""
import json
import os
import urllib.request
import urllib.error

from ghost_chat import handle_chat

GEMINI_URL = "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash:generateContent"
FALLBACK_MODEL_URL = "https://generativelanguage.googleapis.com/v1beta/models/gemini-flash-latest:generateContent"

MAX_WORDS = 300  # per spec Section 5

OFFLINE_FALLBACK = (
    "👻 *The ghost-doctor peers through the mist…* "
    "I sense your vitals shifting like autumn leaves. "
    "Your body whispers secrets only time reveals. "
    "Rest more, move boldly, and I shall return with a fuller vision. "
    "Until then — beware the dark metrics that haunt your nights."
)


def build_prompt(payload: dict) -> str:
    age = payload.get("age", "unknown")
    range_str = payload.get("range", "unknown")
    pace = payload.get("pace", 1.0)
    per_metric = payload.get("perMetricYears", {})
    notable = payload.get("notableEvents", [])

    age_str = f"{age:.1f}" if isinstance(age, (int, float)) else str(age)
    pace_str = f"{pace:.2f}" if isinstance(pace, (int, float)) else str(pace)

    metric_lines = "\n".join(
        f"  - {k}: {v:+.1f} years" for k, v in per_metric.items()
    )
    notable_lines = "\n".join(f"  • {e}" for e in notable)

    return f"""You are a spectral ghost-doctor in a haunted mansion, speaking in creepy but helpful medical language.
You MUST NOT diagnose, prescribe, or invent numbers. You MUST reference only the data below.
Keep the response to {MAX_WORDS} words or fewer.

Patient biological age: {age_str} years (range: {range_str}, pace: {pace_str}×)

Per-metric contributions:
{metric_lines}

Notable events:
{notable_lines}

Provide a creepy but genuinely useful one-paragraph health commentary. End with one actionable tip."""


def call_gemini(prompt: str, api_key: str, model_url: str) -> str:
    body = json.dumps({
        "contents": [{"parts": [{"text": prompt}]}],
        "generationConfig": {"maxOutputTokens": 350, "temperature": 0.8}
    }).encode()

    req = urllib.request.Request(
        f"{model_url}?key={api_key}",
        data=body,
        headers={"Content-Type": "application/json"},
        method="POST"
    )
    with urllib.request.urlopen(req, timeout=25) as resp:
        data = json.loads(resp.read())
    return data["candidates"][0]["content"]["parts"][0]["text"]


def handler(event, context):
    api_key = os.environ.get("GEMINI_API_KEY", "")
    if not api_key:
        return {"statusCode": 500, "body": json.dumps({"error": "GEMINI_API_KEY not set"})}

    try:
        body = json.loads(event.get("body", "{}"))
    except (json.JSONDecodeError, TypeError):
        return {"statusCode": 400, "body": json.dumps({"error": "Invalid JSON body"})}

    if body.get("action") == "chat":
        return handle_chat(body, api_key, (GEMINI_URL, FALLBACK_MODEL_URL))

    prompt = build_prompt(body)

    message = None
    for url in (GEMINI_URL, FALLBACK_MODEL_URL):
        try:
            message = call_gemini(prompt, api_key, url)
            if message:
                break
        except Exception:
            continue

    if not message:
        message = OFFLINE_FALLBACK

    return {
        "statusCode": 200,
        "headers": {"Content-Type": "application/json"},
        "body": json.dumps({"message": message})
    }

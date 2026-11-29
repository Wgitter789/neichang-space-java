"""Opt-in minimal live check. Never print credentials or raw provider errors."""
import json
import os
import sys
import httpx

def check():
    key = os.environ.get("DEEPSEEK_API_KEY", "")
    if not key:
        print("Provider check: API key not configured")
        return 1
    try:
        with httpx.Client(timeout=25, trust_env=False) as client:
            response = client.post(os.environ.get("DEEPSEEK_BASE_URL", "https://api.deepseek.com") + "/chat/completions",
                headers={"Authorization": "Bearer " + key}, json={
                    "model": os.environ.get("DEEPSEEK_MODEL", "deepseek-flash"),
                    "messages": [
                        {"role": "system", "content": 'Return a JSON object. EXAMPLE JSON OUTPUT: {"ok":true}. No other keys or text.'},
                        {"role": "user", "content": 'Return {"ok":true}'}],
                    "response_format": {"type": "json_object"}, "max_tokens": 256,
                    "thinking": {"type": "disabled"}})
            print("Provider check HTTP status:", response.status_code)
            if response.status_code != 200: return 1
            choice = response.json()["choices"][0]
            content = choice["message"].get("content") or ""
            print("Provider finish reason:", choice.get("finish_reason"))
            print("Provider content characters:", len(content.strip()))
            if not content.strip(): return 1
            body = json.loads(content)
            print("Provider JSON check:", body.get("ok") is True)
            return 0 if body.get("ok") is True else 1
    except Exception as exc:
        print("Provider check unavailable:", type(exc).__name__)
        return 1

if __name__ == "__main__": sys.exit(check())

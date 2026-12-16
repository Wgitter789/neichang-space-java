"""Opt-in search acceptance against isolated QA Java/Python services.

Credentials come only from AI_TEST_MEMBER_ACCOUNT/PASSWORD. No preferences or
feedback are written; normal recommendation runs are retained in the QA DB.
"""
import argparse
import json
import os
from pathlib import Path

import httpx


def check(degraded=False, report=None):
    account = os.environ.get("AI_TEST_MEMBER_ACCOUNT", "")
    password = os.environ.get("AI_TEST_MEMBER_PASSWORD", "")
    if not account or not password:
        raise ValueError("Configure isolated QA test credentials in the environment")
    cases = []
    token = None
    with httpx.Client(base_url="http://127.0.0.1:8082", timeout=95, trust_env=False) as client:
        def call(path, body=None, expected=200):
            headers = {"Authorization": "Bearer " + token} if token else {}
            res = client.get(path, headers=headers) if body is None else client.post(path, json=body, headers=headers)
            assert res.status_code == expected, f"{path}: unexpected HTTP {res.status_code}"
            return res.json().get("data")

        try:
            token = call("/api/login", {"account": account, "password": password})["accessToken"]
            before = call("/api/ai/user/preferences")

            def recommend(text, **extra):
                result = call("/api/ai/user/recommendations", {"text": text, "limit": 12, **extra})
                assert result["status"] == ("degraded" if degraded else "complete"), "Wrong execution status"
                assert result["ruleVersion"] == ("catalog-search-v3" if degraded else "rag-v2")
                if not degraded:
                    assert "hybrid" in result["executionSteps"] and "validated" in result["executionSteps"]
                assert all(item["matchEvidence"] and item["reasonCodes"] for item in result["items"])
                cases.append({"question": text, "status": result["status"], "count": len(result["items"]),
                              "titles": [item["title"] for item in result["items"]], "requestId": result["requestId"]})
                print("PASS", text, result["status"], len(result["items"]), flush=True)
                return result

            computer = recommend("计算机")
            assert computer["items"] and all(b["category"] == "计算机与技术" for b in computer["items"])
            backend = recommend("后端开发相关内容")
            titles = [b["title"] for b in backend["items"]]
            for term in ("Spring Boot", "REST API", "Java Web", "FastAPI", "Express"):
                assert any(term in title for title in titles), f"Missing core topic: {term}"
            assert not any("Vue" in title or "图形学" in title for title in titles)
            ranks = [b["matchRank"] for b in backend["items"]]
            assert ranks == sorted(ranks, reverse=True)

            java = recommend("Java 后端，不要 Python，只看当前可借")
            assert len(java["items"]) >= 2
            assert all("Spring Boot" in b["title"] or "Java Web" in b["title"] for b in java["items"])
            assert java["extractedPreferences"]["negativeTags"] == ["Python"]
            assert all(b["available"] > 0 for b in java["items"])
            mystery = recommend("悬疑但不要恐怖")
            assert any("城市谜案" in b["title"] for b in mystery["items"])
            assert not any("午夜旧宅" in b["title"] for b in mystery["items"])
            assert not recommend("深海考古潜水装备史")["items"]
            if degraded:
                call("/api/ai/user/recommendations", {"text": "后端除了 Python"}, expected=422)
            assert call("/api/ai/user/preferences") == before, "Temporary conditions changed long-term preferences"
            output = {"status": "passed", "mode": "degraded" if degraded else "live_model", "cases": cases,
                      "longTermPreferencesUnchanged": True}
            if report:
                Path(report).write_text(json.dumps(output, ensure_ascii=False, indent=2), encoding="utf-8")
        finally:
            if token:
                call("/api/logout", {})


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--degraded", action="store_true")
    parser.add_argument("--report")
    args = parser.parse_args()
    check(args.degraded, args.report)

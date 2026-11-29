"""Opt-in live Java -> Python -> Java acceptance. Requires running services.

Uses existing demo accounts only with --demo-accounts; otherwise credentials
come from AI_TEST_ADMIN_ACCOUNT/PASSWORD and AI_TEST_MEMBER_ACCOUNT/PASSWORD.
Never prints tokens, provider bodies or personal history. Does not save interests.
"""
import argparse
import json
import os
from pathlib import Path

import httpx


def check(demo: bool, url: str, report: str | None):
    checks = []
    sessions = []
    with httpx.Client(base_url=url, timeout=95, trust_env=False) as client:
        def call(path, payload=None, token=None, status=200):
            headers = {"Authorization": "Bearer " + token} if token else {}
            response = (client.get(path, headers=headers) if payload is None
                        else client.post(path, json=payload, headers=headers))
            if response.status_code != status:
                raise AssertionError(f"{path}: expected {status}, received {response.status_code}")
            return response.json().get("data")

        def login(kind, default_account, default_password):
            account = os.environ.get(f"AI_TEST_{kind}_ACCOUNT", default_account if demo else "")
            password = os.environ.get(f"AI_TEST_{kind}_PASSWORD", default_password if demo else "")
            if not account or not password:
                raise ValueError("Configure test credentials or opt in to --demo-accounts")
            token = call("/api/login", {"account": account, "password": password})["accessToken"]
            sessions.append(token)
            return token

        try:
            admin = login("ADMIN", "admin", os.getenv("DEMO_ADMIN_PASSWORD", ""))
            member = login("MEMBER", "reader", os.getenv("DEMO_READER_PASSWORD", ""))
            call("/api/ai/admin/analysis", {"question": "最近一周借阅情况"}, member, 403)
            call("/internal/ai/analytics/query", {}, member, 401)
            checks.append("member_and_internal_authorization")

            analysis = call("/api/ai/admin/analysis", {
                "question": "最近一个月哪些图书分类借阅最多，与前一个等长周期相比有什么变化？"
            }, admin)
            assert analysis["status"] in ("complete", "summary_unavailable"), "Admin workflow degraded"
            assert analysis["plan"]["domain"] == "book", "Wrong analysis domain"
            plan = {key: analysis["plan"][key] for key in
                    ("domain", "startTime", "endTime", "comparison", "spaceType", "limit")}
            fixed = call("/api/ai/admin/statistics", plan, admin)
            for key in ("metrics", "chartData", "tableData", "evidence"):
                assert analysis[key] == fixed[key], f"AI changed Java {key}"
            assert all(ref in analysis["evidence"] for row in analysis["insights"]
                       for ref in row["evidenceRefs"])
            checks.append("admin_live_graph_and_exact_java_evidence")

            space = call("/api/ai/admin/analysis", {
                "question": "最近一周哪些自习区预约计划覆盖率偏低，和前一个等长周期相比如何？"
            }, admin)
            assert space["status"] in ("complete", "summary_unavailable"), "Space workflow degraded"
            assert space["plan"]["domain"] == "space" and space["plan"]["spaceType"] == "seat"
            areas = next(table["rows"] for table in space["tableData"] if table["id"] == "space.areas")
            assert len(areas) == 3, "Study areas missing, including zero-reservation areas"
            checks.append("space_live_graph_includes_all_study_areas")

            before = call("/api/ai/user/preferences", token=member)
            recommended = call("/api/ai/user/recommendations", {
                "text": "想读历史，排除恐怖，仅推荐当前可借的书", "availableOnly": True, "limit": 6
            }, member)
            assert recommended["status"] == "complete", "User workflow degraded"
            extracted = recommended["extractedPreferences"]
            assert "恐怖" in extracted["negativeTags"] and extracted["availableOnly"]
            assert call("/api/ai/user/preferences", token=member) == before, "Temporary interests persisted"
            catalog = call("/api/library/books", token=member)["items"]
            valid_ids = {book["id"] for book in catalog}
            assert recommended["items"], "Demo catalog unexpectedly has no candidates"
            assert all(book["bookId"] in valid_ids and book["available"] > 0
                       and book["reasonCodes"] for book in recommended["items"])
            if demo:
                assert sum(book["category"] == "历史与文化" and book["matchedTags"]
                           != [] for book in recommended["items"]) >= 2, "Demo themes missing"
            call("/api/ai/user/feedback", {"runId": recommended["runId"],
                 "bookId": recommended["items"][0]["bookId"], "action": "favorite"}, admin, 403)
            checks.append("user_live_graph_catalog_preferences_and_feedback_ownership")
            output = {"status": "passed", "checks": checks,
                      "adminStatus": analysis["status"], "spaceStatus": space["status"],
                      "userStatus": recommended["status"], "recommendationCount": len(recommended["items"])}
            if report:
                Path(report).write_text(json.dumps(output, ensure_ascii=False, indent=2), encoding="utf-8")
            print(json.dumps(output, ensure_ascii=False))
        finally:
            for token in sessions:
                call("/api/logout", {}, token)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--demo-accounts", action="store_true")
    parser.add_argument("--url", default="http://127.0.0.1:8080")
    parser.add_argument("--report")
    args = parser.parse_args()
    check(args.demo_accounts, args.url, args.report)

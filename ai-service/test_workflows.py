import json
import unittest
from types import SimpleNamespace

import httpx
from fastapi.testclient import TestClient
from app import (AdminPlan, Context, Explanation, Unsupported, admin_graph, user_graph,
                 app, grounded_suggestions, select_evidence, analytics_query, recommendations_compute)


class FakeModel:
    def __init__(self, answers): self.answers = iter(answers)
    def bind(self, **kwargs): return self
    async def ainvoke(self, messages):
        answer = next(self.answers)
        if isinstance(answer, Exception): raise answer
        return SimpleNamespace(content=json.dumps(answer))


class ValidationTests(unittest.TestCase):
    def test_time_boundaries(self):
        q = AdminPlan(domain="space", days=7).query("2026-11-26T12:00:00+08:00")
        self.assertEqual(q["startTime"], "2026-11-19T00:00:00+08:00")
        self.assertEqual(q["endTime"], "2026-11-26T00:00:00+08:00")
        q = AdminPlan(domain="book", period="last_month").query("2026-11-26T12:00:00+08:00")
        self.assertEqual(q["startTime"], "2026-10-01T00:00:00+08:00")
        with self.assertRaises(Unsupported): AdminPlan(domain="unsupported").query("2026-11-26T00:00:00Z")

    def test_numeric_and_unknown_evidence_are_rejected(self):
        result = grounded_suggestions(Explanation(suggestions=[
            {"text": "下降了20%", "evidenceRefs": ["x"]},
            {"text": "可检查空间开放安排", "evidenceRefs": ["unknown"]},
            {"text": "可检查空间开放安排", "evidenceRefs": ["x"]}]), {"x": {"value": 1}})
        self.assertEqual(len(result), 1)

    def test_custom_time_requires_timezone_and_valid_range(self):
        for start, end in [("invalid", "2026-11-26T00:00:00+08:00"),
                           ("2026-11-19T00:00:00", "2026-11-26T00:00:00"),
                           ("2026-11-26T00:00:00+08:00", "2026-11-19T00:00:00+08:00"),
                           ("2026-01-01T00:00:00+08:00", "2026-11-26T00:00:00+08:00")]:
            with self.subTest(start=start, end=end), self.assertRaises(Unsupported):
                AdminPlan(domain="book", period="custom", startTime=start, endTime=end).query("2026-11-26T12:00:00+08:00")

    def test_future_end_is_clamped_and_graphs_have_separate_tools(self):
        plan = AdminPlan(domain="book", period="custom", startTime="2026-11-19T00:00:00+08:00",
                         endTime="2026-11-30T00:00:00+08:00").query("2026-11-26T12:00:00+08:00")
        self.assertEqual(plan["endTime"], "2026-11-26T12:00:00+08:00")
        self.assertIn("statistics", admin_graph.get_graph().nodes)
        self.assertNotIn("recommend", admin_graph.get_graph().nodes)
        self.assertIn("recommend", user_graph.get_graph().nodes)
        for adapter in (analytics_query, recommendations_compute):
            self.assertNotIn("context", adapter.tool_call_schema.model_json_schema()["properties"])

    def test_combined_report_does_not_drop_later_domains(self):
        evidence = {"book.borrowCount": {"value": 5}}
        evidence.update({f"book.trend:{i}": {"value": i} for i in range(90)})
        evidence.update({"space.requests": {"value": 7}, "space.areas:0": {"planCoverage": 10},
                         "users.active": {"value": 2}, "users.segments:0": {"value": 1}})
        selected = select_evidence(evidence)
        self.assertLessEqual(len(selected), 45)
        self.assertIn("space.areas:0", selected)
        self.assertIn("users.segments:0", selected)
        self.assertIn("users.active", selected)


class WorkflowTests(unittest.IsolatedAsyncioTestCase):
    async def test_admin_tool_and_summary_failure(self):
        seen = []
        def respond(req):
            seen.append(req)
            return httpx.Response(200, json={"code": "OK", "data": {
                "summary": "实际借阅 3次", "metrics": [{"value": 3}], "evidence": {"book.borrowCount": {"value": 3}}, "limitations": []}})
        async with httpx.AsyncClient(transport=httpx.MockTransport(respond)) as client:
            ctx = Context("t"*64, "s"*48, "http://java", FakeModel([{"domain": "book", "days": 7}, RuntimeError()]), client)
            out = await admin_graph.ainvoke({"request": {"question": "最近一周借阅情况"}, "now": "2026-11-26T00:00:00Z"}, context=ctx)
        self.assertEqual(out["result"]["metrics"][0]["value"], 3)
        self.assertEqual(out["result"]["status"], "summary_unavailable")
        self.assertEqual(seen[0].headers["X-AI-Task"], "t"*64)
        self.assertNotIn("task", json.loads(seen[0].content))

    async def test_user_graph_does_not_persist_temporary_preferences(self):
        seen = []
        def respond(req):
            seen.append(json.loads(req.content))
            self.assertEqual(req.url.path, "/internal/ai/recommendations/compute")
            return httpx.Response(200, json={"code": "OK", "data": {"items": [{"bookId": 7, "reason": "来自Java"}]}})
        async with httpx.AsyncClient(transport=httpx.MockTransport(respond)) as client:
            ctx = Context("t"*64, "s"*48, "http://java", FakeModel([{"positiveTags": ["悬疑"], "negativeTags": ["恐怖"]}]), client)
            out = await user_graph.ainvoke({"request": {"text": "悬疑但不要恐怖", "availableOnly": True}, "now": "2026-11-26T00:00:00Z"}, context=ctx)
        self.assertTrue(seen[0]["availableOnly"])
        self.assertEqual(out["result"]["_parsedQuery"], seen[0])
        self.assertEqual(out["result"]["items"][0]["reason"], "来自Java")

    async def test_original_constraints_and_java_explanation_survive_model_output(self):
        seen = []
        java_plan = {"positiveTags": ["Java", "后端开发"], "negativeTags": ["Python"], "availableOnly": True}
        def respond(req):
            seen.append(json.loads(req.content))
            return httpx.Response(200, json={"code": "OK", "data": {"items": [], "extractedPreferences": java_plan}})
        async with httpx.AsyncClient(transport=httpx.MockTransport(respond)) as client:
            ctx = Context("t"*64, "s"*48, "http://java", FakeModel([{
                "positiveTags": ["后端开发"], "requiredTags": ["Java"], "negativeTags": [], "matchMode": "all"}]), client)
            text = "Java 后端，不要 Python，只看当前可借"
            out = await user_graph.ainvoke({"request": {"text": text}, "now": "2026-12-02T00:00:00Z"}, context=ctx)
        self.assertEqual(seen[0]["text"], text)
        self.assertEqual(seen[0]["requiredTags"], ["Java"])
        self.assertNotIn("searchHints", seen[0])
        self.assertEqual(out["result"]["extractedPreferences"], java_plan)

    def test_service_authentication(self):
        client = TestClient(app)
        self.assertEqual(client.post("/v1/admin/analyze", json={}).status_code, 401)


if __name__ == "__main__": unittest.main()

"""Run with python -m unittest discover in ai-service. No external model calls."""
import json
import unittest
from pathlib import Path

import httpx
import app
import retrieval
import operations
from test_workflows import FakeModel


def catalog():
    path = Path(__file__).resolve().parents[1] / "examples/catalog.json"
    rows = json.loads(path.read_text(encoding="utf8"))["books"]
    return [dict(row, bookId=i+1, available=1, borrowed=False) for i, row in enumerate(rows)]


class RetrievalTests(unittest.TestCase):
    @unittest.skipUnless((retrieval.MODEL / "model_quantized.onnx").is_file(), "install_model.py required")
    def test_natural_language_recall(self):
        books = catalog()
        for question, expected in [
            ("我总是在意别人的评价，想摆脱这种困扰", "被讨厌的勇气"),
            ("想知道为什么背过的知识很快就忘了", "认知天性"),
            ("想知道宇宙是否有起点", "时间简史"),
            ("电商大促时大量用户同时下单，怎样减轻数据库压力", "Redis"),
        ]:
            indices, dense = retrieval.hybrid([retrieval.document(b) for b in books], [question], 5)
            self.assertTrue(dense)
            self.assertTrue(any(expected in books[i]["title"] for i in indices))

    def test_hard_filters_precede_search(self):
        books = catalog()[:3]
        books[0]["borrowed"] = True
        books[1]["available"] = 0
        result, _ = retrieval.retrieve({"catalog": books}, dict(availableOnly=True, excludeBorrowed=True,
            text="随便", searchQueries=[], positiveTags=[], negativeTags=["算法"]), False)
        self.assertEqual(result, [])

    def test_low_sample_and_zero_denominator(self):
        for n, rate in [(0, None), (3, 100)]:
            findings, _ = operations.diagnose({"evidence": {"space.eligible": {"value": n},
                "space.noShowRate": {"value": rate}}}, "未签到")
            self.assertIn("样本不足", findings[0]["title"])


class AgentTests(unittest.IsolatedAsyncioTestCase):
    async def reader(self, answers):
        ctx = app.Context("t"*64, "s"*48, "http://java", FakeModel(answers))
        return await app.user_graph.ainvoke({"request": {"text": "我想学开发", "catalog": catalog()},
                                           "now": "2026-12-16T00:00:00Z"}, context=ctx)

    async def test_malformed_model_response_is_repaired(self):
        out = await self.reader([{"positiveTags": None}, {"clarification": "请补充目标"}])
        self.assertEqual(out["result"]["intent"]["clarification"], "请补充目标")

    async def test_clarification(self):
        out = await self.reader([{"clarification": "想学习哪个方向？"}])
        self.assertTrue(out["result"]["intent"]["clarification"])
        self.assertNotIn("hybrid", out["steps"])

    async def test_bad_ids_and_quotes_rejected_and_retry_bounded(self):
        invalid = {"items": [{"bookId": 999, "quote": "虚构标题", "reason": "不存在"},
                             {"bookId": 1, "quote": "这本书没有这个句子", "reason": "无依据"}]}
        out = await self.reader([{"positiveTags": ["Java"]}, invalid, invalid])
        self.assertEqual(out["result"]["items"], [])
        self.assertEqual(out["steps"].count("widen_search"), 1)

    async def test_drilldown_and_period_difference(self):
        def respond(req):
            if req.url.path.endswith("attendance"):
                data = {"space.hours:0": dict(label="二楼 08:00", eligible=30, missed=12, noShowRate=40, kind="seat")}
            else:
                data = {"space.noShowRate": dict(value=18, previous=7),
                        "space.eligible": dict(value=100, previous=100)}
            return httpx.Response(200, json={"code": "OK", "data": {"evidence": data, "tableData": []}})
        async with httpx.AsyncClient(transport=httpx.MockTransport(respond)) as client:
            ctx = app.Context("t"*64, "s"*48, "http://java", FakeModel([{"domain":"space"}, {}]), client)
            out = await app.admin_graph.ainvoke({"request":{"question":"空位的原因？"},
                "now":"2026-12-16T00:00:00Z"}, context=ctx)
        self.assertIn("attendance_drilldown", out["steps"])
        findings = out["result"]["diagnostics"]
        self.assertIn("+11.0 个百分点", findings[0]["detail"])
        self.assertIn("12/30", findings[1]["detail"])
        self.assertNotIn("最高", findings[1]["title"])
        self.assertFalse(out["result"]["insights"])

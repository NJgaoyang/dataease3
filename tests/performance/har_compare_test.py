"""Synthetic HAR tests; no live queries or credentials."""
import importlib.util
import json
import re
import unittest
from pathlib import Path

spec = importlib.util.spec_from_file_location(
    "har_compare", Path(__file__).resolve().parents[2] / "scripts" / "compare-dashboard-har.py"
)
har = importlib.util.module_from_spec(spec)
spec.loader.exec_module(har)


def entry(path, second, duration, body=None, status=200):
    content = {} if body is None else {"text": json.dumps(body)}
    return {
        "startedDateTime": f"2026-12-08T12:00:{second:02d}.000Z",
        "time": duration,
        "request": {"url": "https://example.invalid" + path},
        "response": {"status": status, "content": content},
        "timings": {"wait": duration / 2},
    }


class HarCompareTest(unittest.TestCase):
    def test_progressive_empty_poll_is_not_a_result(self):
        entries = [
            entry("/index", 0, 100),
            entry("/chartData/getData/batch/start", 1, 10, {"code": 0, "data": {"available": True, "items": []}}),
            entry("/chartData/getData/batch/poll", 2, 20, {"code": 0, "data": {"available": True, "items": []}}),
            entry("/chartData/getData/batch/poll", 3, 30, {"code": 0, "data": {"available": True, "items": [{"code": 0}, {"code": 70001}]}}),
            entry("/chartData/getData/batch/poll", 4, 40, {"code": 0, "data": {"available": True, "items": [{"code": 0}]}}),
        ]
        result = har.summarize(entries, re.compile("/chartData/getData"), True)
        self.assertEqual(result["query_http_requests"], 4)
        self.assertEqual(result["empty_batch_responses"], 2)
        self.assertEqual(result["completed_query_items_or_http_responses"], 2)
        self.assertEqual(result["http_or_detected_item_errors"], 1)
        self.assertEqual(result["first_observed_result_ms_from_first_har_request"], 3030)
        self.assertEqual(result["last_observed_result_ms_from_first_har_request"], 4040)

    def test_missing_batch_body_does_not_invent_result(self):
        result = har.summarize(
            [entry("/chartData/getData/batch/poll", 1, 50)],
            re.compile("/chartData/getData"), True,
        )
        self.assertEqual(result["responses_without_inspectable_json"], 1)
        self.assertIsNone(result["first_observed_result_ms_from_first_har_request"])

    def test_other_system_application_code_is_not_guessed(self):
        result = har.summarize(
            [entry("/query", 1, 50, {"code": 200}), entry("/query", 2, 20, status=403)],
            re.compile("/query"),
        )
        self.assertEqual(result["completed_query_items_or_http_responses"], 1)
        self.assertEqual(result["http_or_detected_item_errors"], 1)

    def test_missing_endpoint_matches_are_rejected(self):
        with self.assertRaises(ValueError):
            har.summarize([entry("/other", 1, 50)], re.compile("/query"))


if __name__ == "__main__":
    unittest.main()

#!/usr/bin/env python3
"""alert-relay 单元测试（仅标准库）：python deploy/monitoring/alert-relay/test_relay.py"""
from __future__ import annotations

import json
import os
import threading
import unittest
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import relay


class _MockFeishu(BaseHTTPRequestHandler):
    """模拟飞书群机器人：记录收到的 JSON，按 respond 返回。"""

    received: list = []
    respond = (200, '{"code":0,"msg":"success"}')

    def do_POST(self) -> None:  # noqa: N802
        length = int(self.headers.get("Content-Length") or 0)
        body = self.rfile.read(length)
        type(self).received.append(json.loads(body.decode("utf-8")))
        code, payload = type(self).respond
        data = payload.encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def log_message(self, format, *args) -> None:  # noqa: A002
        pass


class RelayTest(unittest.TestCase):
    def _start(self, handler):
        server = ThreadingHTTPServer(("127.0.0.1", 0), handler)
        threading.Thread(target=server.serve_forever, daemon=True).start()
        # addCleanup 为 LIFO：先 shutdown 停止 serve_forever，再 server_close 关监听
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        return server, f"http://127.0.0.1:{server.server_address[1]}"

    def _sample(self, status="firing", count=1):
        return {
            "version": "4",
            "status": status,
            "receiver": "feishu-relay",
            "alerts": [
                {
                    "status": status,
                    "labels": {"alertname": f"YushouApiDown{i}", "severity": "critical", "instance": "api:8080"},
                    "annotations": {"summary": "御助手 API 不可达", "description": "检查容器"},
                    "startsAt": "2026-12-29T11:00:00Z",
                    "endsAt": "0001-01-01T00:00:00Z" if status == "firing" else "2026-12-29T11:10:00Z",
                }
                for i in range(count)
            ],
        }

    def test_card_firing_contains_keyword_and_fields(self):
        message = relay.build_feishu_payload(self._sample(), keyword="御助手告警")
        self.assertEqual(message["msg_type"], "interactive")
        card = message["card"]
        self.assertEqual(card["header"]["template"], "red")
        title = card["header"]["title"]["content"]
        self.assertIn("御助手告警", title)
        self.assertIn("告警", title)
        content = card["elements"][0]["text"]["content"]
        self.assertIn("YushouApiDown0", content)
        self.assertIn("api:8080", content)
        self.assertIn("御助手 API 不可达", content)
        self.assertNotIn("恢复：", content)

    def test_card_resolved_is_green_with_recovery_time(self):
        message = relay.build_feishu_payload(self._sample(status="resolved"), keyword="御助手告警")
        card = message["card"]
        self.assertEqual(card["header"]["template"], "green")
        self.assertIn("已恢复", card["header"]["title"]["content"])
        self.assertIn("恢复：", card["elements"][0]["text"]["content"])

    def test_card_overflow_and_truncation(self):
        payload = self._sample(count=13)
        payload["alerts"][0]["annotations"]["description"] = "长" * 500
        card = relay.build_feishu_card(payload, keyword="御助手告警")
        self.assertEqual(len(card["card"]["elements"]), 11)
        self.assertIn("另有 3 条", card["card"]["elements"][-1]["text"]["content"])
        first = card["card"]["elements"][0]["text"]["content"]
        self.assertLess(len(first), 500)

    def test_signature_present_only_when_secret_set(self):
        unsigned = relay.build_feishu_payload(self._sample())
        self.assertNotIn("sign", unsigned)
        signed = relay.build_feishu_payload(self._sample(), secret="s3cret")
        self.assertIn("timestamp", signed)
        self.assertEqual(signed["sign"], relay.feishu_sign("s3cret", signed["timestamp"]))
        self.assertNotEqual(signed["sign"], relay.feishu_sign("other", signed["timestamp"]))

    def test_handler_skips_when_webhook_missing(self):
        os.environ.pop("FEISHU_ALERT_WEBHOOK", None)
        server, base = self._start(relay.RelayHandler)
        req = urllib.request.Request(f"{base}/webhook", data=json.dumps(self._sample()).encode(), method="POST")
        with urllib.request.urlopen(req, timeout=3) as resp:
            self.assertEqual(resp.status, 204)
        with urllib.request.urlopen(f"{base}/healthz", timeout=3) as resp:
            self.assertEqual(resp.status, 200)

    def test_handler_end_to_end_to_mock_feishu(self):
        _MockFeishu.received = []
        _MockFeishu.respond = (200, '{"code":0,"msg":"success"}')
        feishu, feishu_base = self._start(_MockFeishu)
        os.environ["FEISHU_ALERT_WEBHOOK"] = f"{feishu_base}/hook"
        os.environ["FEISHU_ALERT_SECRET"] = "test-secret"
        os.environ["FEISHU_ALERT_KEYWORD"] = "御助手告警"
        self.addCleanup(lambda: os.environ.pop("FEISHU_ALERT_WEBHOOK", None))
        self.addCleanup(lambda: os.environ.pop("FEISHU_ALERT_SECRET", None))
        self.addCleanup(lambda: os.environ.pop("FEISHU_ALERT_KEYWORD", None))
        server, base = self._start(relay.RelayHandler)
        req = urllib.request.Request(f"{base}/webhook", data=json.dumps(self._sample()).encode(), method="POST")
        with urllib.request.urlopen(req, timeout=5) as resp:
            self.assertEqual(resp.status, 200)
        self.assertEqual(len(_MockFeishu.received), 1)
        sent = _MockFeishu.received[0]
        self.assertEqual(sent["msg_type"], "interactive")
        self.assertIn("sign", sent)
        self.assertIn("御助手告警", sent["card"]["header"]["title"]["content"])

    def test_handler_feishu_business_error_returns_200_no_retry(self):
        _MockFeishu.received = []
        _MockFeishu.respond = (200, '{"code":19024,"msg":"Key Words Not Found"}')
        feishu, feishu_base = self._start(_MockFeishu)
        os.environ["FEISHU_ALERT_WEBHOOK"] = f"{feishu_base}/hook"
        self.addCleanup(lambda: os.environ.pop("FEISHU_ALERT_WEBHOOK", None))
        server, base = self._start(relay.RelayHandler)
        req = urllib.request.Request(f"{base}/webhook", data=json.dumps(self._sample()).encode(), method="POST")
        with urllib.request.urlopen(req, timeout=5) as resp:
            self.assertEqual(resp.status, 200)
        self.assertEqual(len(_MockFeishu.received), 1)

    def test_post_to_feishu_network_error_is_retryable(self):
        ok, retryable, detail = relay.post_to_feishu("http://127.0.0.1:1/hook", {"msg_type": "interactive"}, timeout=1)
        self.assertFalse(ok)
        self.assertTrue(retryable)
        self.assertIn("network error", detail)


if __name__ == "__main__":
    unittest.main()

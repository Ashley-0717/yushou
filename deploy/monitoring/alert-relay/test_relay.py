#!/usr/bin/env python3
"""alert-relay 单元测试（仅标准库）：python deploy/monitoring/alert-relay/test_relay.py"""
from __future__ import annotations

import json
import threading
import unittest
import urllib.error
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import relay


class _MockFeishu(BaseHTTPRequestHandler):
    """模拟飞书开放平台：tenant_access_token 换取、im/v1/messages 发消息、im/v1/chats 列群。"""

    token_seq = ["t-1", "t-2"]
    message_codes: list[int] = []
    chats: list[dict] = [{"chat_id": "oc_a", "name": "值班群"}]
    token_requests: list[dict] = []
    message_requests: list[dict] = []

    @classmethod
    def reset(cls) -> None:
        cls.token_seq = ["t-1", "t-2"]
        cls.message_codes = []
        cls.chats = [{"chat_id": "oc_a", "name": "值班群"}]
        cls.token_requests = []
        cls.message_requests = []

    def _json(self, code: int, body: dict) -> None:
        data = json.dumps(body, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_POST(self) -> None:  # noqa: N802
        length = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(length)
        parsed = json.loads(raw.decode("utf-8")) if raw else {}
        cls = type(self)
        if self.path.startswith("/open-apis/auth/v3/tenant_access_token/internal"):
            cls.token_requests.append({"body": parsed})
            idx = min(len(cls.token_requests) - 1, len(cls.token_seq) - 1)
            self._json(200, {
                "code": 0,
                "msg": "ok",
                "tenant_access_token": cls.token_seq[idx],
                "expire": 7200,
            })
        elif self.path.startswith("/open-apis/im/v1/messages"):
            cls.message_requests.append({
                "path": self.path,
                "auth": self.headers.get("Authorization"),
                "content_type": self.headers.get("Content-Type"),
                "body": parsed,
            })
            code = cls.message_codes.pop(0) if cls.message_codes else 0
            if code == 0:
                self._json(200, {
                    "code": 0,
                    "msg": "success",
                    "data": {"message_id": f"om_{len(cls.message_requests)}"},
                })
            else:
                self._json(200, {"code": code, "msg": "mock error"})
        else:
            self._json(404, {"code": 404})

    def do_GET(self) -> None:  # noqa: N802
        if self.path.startswith("/open-apis/im/v1/chats"):
            self._json(200, {"code": 0, "msg": "success", "data": {"items": type(self).chats, "has_more": False}})
        else:
            self._json(404, {"code": 404})

    def log_message(self, format, *args) -> None:  # noqa: A002
        pass


class RelayTest(unittest.TestCase):
    def setUp(self) -> None:
        _MockFeishu.reset()

    def _start(self, handler):
        server = ThreadingHTTPServer(("127.0.0.1", 0), handler)
        threading.Thread(target=server.serve_forever, daemon=True).start()
        # addCleanup 为 LIFO：先 shutdown 停止 serve_forever，再 server_close 关监听
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        return server, f"http://127.0.0.1:{server.server_address[1]}"

    def _feishu(self):
        _, base = self._start(_MockFeishu)
        return relay.FeishuClient(base, "cli_test", "secret_test", timeout=3)

    def _relay(self, client, chat_id="oc_test", keyword="御助手告警"):
        server = relay.create_server(0, client=client, chat_id=chat_id, keyword=keyword)
        threading.Thread(target=server.serve_forever, daemon=True).start()
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        return f"http://127.0.0.1:{server.server_address[1]}"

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

    def _post_webhook(self, base, payload):
        request = urllib.request.Request(
            f"{base}/webhook",
            data=json.dumps(payload).encode("utf-8"),
            headers={"Content-Type": "application/json"},
            method="POST",
        )
        try:
            with urllib.request.urlopen(request, timeout=5) as response:
                return response.status
        except urllib.error.HTTPError as exc:
            return exc.code

    def test_card_firing_contains_keyword_and_fields(self):
        card = relay.build_feishu_card(self._sample(), keyword="御助手告警")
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
        card = relay.build_feishu_card(self._sample(status="resolved"), keyword="御助手告警")
        self.assertEqual(card["header"]["template"], "green")
        self.assertIn("已恢复", card["header"]["title"]["content"])
        self.assertIn("恢复：", card["elements"][0]["text"]["content"])

    def test_card_overflow_and_truncation(self):
        payload = self._sample(count=13)
        payload["alerts"][0]["annotations"]["description"] = "长" * 500
        card = relay.build_feishu_card(payload, keyword="御助手告警")
        self.assertEqual(len(card["elements"]), 11)
        self.assertIn("另有 3 条", card["elements"][-1]["text"]["content"])
        self.assertLess(len(card["elements"][0]["text"]["content"]), 500)

    def test_open_api_body_shape(self):
        body = relay.build_open_api_body(self._sample(), "oc_test", keyword="御助手告警")
        self.assertEqual(body["receive_id"], "oc_test")
        self.assertEqual(body["msg_type"], "interactive")
        self.assertIsInstance(body["content"], str)
        card = json.loads(body["content"])
        self.assertEqual(card["header"]["template"], "red")
        self.assertEqual(len(card["elements"]), 1)

    def test_handler_skips_when_chat_id_missing(self):
        client = self._feishu()
        base = self._relay(client, chat_id="")
        self.assertEqual(self._post_webhook(base, self._sample()), 204)
        self.assertEqual(len(_MockFeishu.token_requests), 0)
        self.assertEqual(len(_MockFeishu.message_requests), 0)
        with urllib.request.urlopen(f"{base}/healthz", timeout=3) as response:
            self.assertEqual(response.status, 200)

    def test_handler_skips_when_client_missing(self):
        base = self._relay(None, chat_id="oc_test")
        self.assertEqual(self._post_webhook(base, self._sample()), 204)
        self.assertEqual(len(_MockFeishu.message_requests), 0)

    def test_handler_end_to_end_sends_open_api_card(self):
        base = self._relay(self._feishu(), chat_id="oc_test", keyword="御助手告警")
        self.assertEqual(self._post_webhook(base, self._sample()), 200)
        self.assertEqual(len(_MockFeishu.token_requests), 1)
        self.assertEqual(len(_MockFeishu.message_requests), 1)
        token_req = _MockFeishu.token_requests[0]["body"]
        self.assertEqual(token_req, {"app_id": "cli_test", "app_secret": "secret_test"})
        sent = _MockFeishu.message_requests[0]
        self.assertEqual(sent["path"], "/open-apis/im/v1/messages?receive_id_type=chat_id")
        self.assertEqual(sent["auth"], "Bearer t-1")
        self.assertEqual(sent["body"]["receive_id"], "oc_test")
        self.assertEqual(sent["body"]["msg_type"], "interactive")
        card = json.loads(sent["body"]["content"])
        self.assertIn("御助手告警", card["header"]["title"]["content"])
        self.assertIn("YushouApiDown0", card["elements"][0]["text"]["content"])

    def test_token_cached_between_requests(self):
        base = self._relay(self._feishu(), chat_id="oc_test")
        self.assertEqual(self._post_webhook(base, self._sample()), 200)
        self.assertEqual(self._post_webhook(base, self._sample(status="resolved")), 200)
        self.assertEqual(len(_MockFeishu.token_requests), 1)
        self.assertEqual(len(_MockFeishu.message_requests), 2)
        self.assertEqual(_MockFeishu.message_requests[1]["auth"], "Bearer t-1")

    def test_invalid_token_refreshes_and_retries_once(self):
        _MockFeishu.message_codes = [99991663]
        base = self._relay(self._feishu(), chat_id="oc_test")
        self.assertEqual(self._post_webhook(base, self._sample()), 200)
        self.assertEqual(len(_MockFeishu.token_requests), 2)
        self.assertEqual(len(_MockFeishu.message_requests), 2)
        self.assertEqual(_MockFeishu.message_requests[0]["auth"], "Bearer t-1")
        self.assertEqual(_MockFeishu.message_requests[1]["auth"], "Bearer t-2")

    def test_feishu_business_error_returns_200_no_retry(self):
        _MockFeishu.message_codes = [230002]
        base = self._relay(self._feishu(), chat_id="oc_test")
        self.assertEqual(self._post_webhook(base, self._sample()), 200)
        self.assertEqual(len(_MockFeishu.message_requests), 1)

    def test_network_error_returns_502_for_alertmanager_retry(self):
        client = relay.FeishuClient("http://127.0.0.1:1", "cli_test", "secret_test", timeout=1)
        base = self._relay(client, chat_id="oc_test")
        self.assertEqual(self._post_webhook(base, self._sample()), 502)

    def test_list_chats(self):
        client = self._feishu()
        self.assertEqual(client.list_chats(), [{"chat_id": "oc_a", "name": "值班群"}])


if __name__ == "__main__":
    unittest.main()

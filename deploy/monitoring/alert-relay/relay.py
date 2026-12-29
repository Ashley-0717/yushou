#!/usr/bin/env python3
"""F1 告警通知转发器：Alertmanager Webhook -> 飞书群自定义机器人（卡片消息）。

只依赖 Python 标准库；由 docker-compose 的 alert-relay 服务运行，不对外暴露端口。
环境变量：
  FEISHU_ALERT_WEBHOOK  飞书群自定义机器人 webhook 地址；为空时只记录日志、返回 204（不报错、不重试）
  FEISHU_ALERT_SECRET   机器人开启"签名校验"时的密钥（可选）
  FEISHU_ALERT_KEYWORD  消息前缀关键词（机器人开启"自定义关键词"时需包含在消息中；默认"御助手告警"）
  RELAY_PORT            监听端口，默认 9099
"""
from __future__ import annotations

import base64
import hashlib
import hmac
import json
import logging
import os
import time
import urllib.error
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any

LOG = logging.getLogger("alert-relay")

MAX_BODY_BYTES = 1024 * 1024
MAX_ALERTS_IN_CARD = 10
MAX_TEXT_PER_FIELD = 300
DEFAULT_KEYWORD = "御助手告警"
FEISHU_TIMEOUT_SECONDS = 5.0


def _truncate(text: Any, limit: int = MAX_TEXT_PER_FIELD) -> str:
    value = str(text or "").strip()
    return value if len(value) <= limit else value[: limit - 1] + "…"


def feishu_sign(secret: str, timestamp: str) -> str:
    """飞书自定义机器人签名：以 "{timestamp}\\n{secret}" 为 key，对空串做 HMAC-SHA256 再 Base64。"""
    string_to_sign = f"{timestamp}\n{secret}"
    digest = hmac.new(string_to_sign.encode("utf-8"), b"", digestmod=hashlib.sha256).digest()
    return base64.b64encode(digest).decode("utf-8")


def build_feishu_card(payload: dict, keyword: str = "") -> dict:
    """把 Alertmanager webhook payload（v4）转换为飞书卡片消息（msg_type=interactive）。"""
    status = str(payload.get("status") or "firing")
    alerts = payload.get("alerts") or []
    resolved = status == "resolved"
    prefix = f"{keyword} " if keyword else ""
    header = f"{prefix}[{'已恢复' if resolved else '告警'}] {len(alerts)} 条 · {payload.get('receiver') or 'yushou'}"
    elements: list[dict] = []
    for alert in alerts[:MAX_ALERTS_IN_CARD]:
        labels = alert.get("labels") or {}
        annotations = alert.get("annotations") or {}
        name = labels.get("alertname") or "unknown"
        severity = labels.get("severity") or "-"
        instance = labels.get("instance") or labels.get("job") or "-"
        lines = [
            f"**{name}**（{severity}）",
            f"实例：{instance}",
            f"摘要：{_truncate(annotations.get('summary'))}",
        ]
        description = _truncate(annotations.get("description"))
        if description:
            lines.append(f"详情：{description}")
        lines.append(f"开始：{alert.get('startsAt') or '-'}")
        if resolved:
            lines.append(f"恢复：{alert.get('endsAt') or '-'}")
        elements.append({"tag": "div", "text": {"tag": "lark_md", "content": "\n".join(lines)}})
    if len(alerts) > MAX_ALERTS_IN_CARD:
        elements.append({
            "tag": "div",
            "text": {
                "tag": "lark_md",
                "content": f"另有 {len(alerts) - MAX_ALERTS_IN_CARD} 条告警，详见 Alertmanager 页面。",
            },
        })
    if not elements:
        elements.append({"tag": "div", "text": {"tag": "lark_md", "content": "（空告警组）"}})
    return {
        "msg_type": "interactive",
        "card": {
            "config": {"wide_screen_mode": True},
            "header": {
                "template": "green" if resolved else "red",
                "title": {"tag": "plain_text", "content": header[:120]},
            },
            "elements": elements,
        },
    }


def build_feishu_payload(payload: dict, secret: str = "", keyword: str = "") -> dict:
    """卡片消息 + 可选签名（开启签名校验时飞书要求 timestamp 与 sign 同传）。"""
    message = build_feishu_card(payload, keyword=keyword)
    if secret:
        timestamp = str(int(time.time()))
        message["timestamp"] = timestamp
        message["sign"] = feishu_sign(secret, timestamp)
    return message


def _feishu_response_ok(http_status: int, body: str) -> tuple[bool, str]:
    """解析飞书机器人响应：HTTP 200 且业务 code==0（或旧版 StatusCode==0）才算成功。"""
    if http_status != 200:
        return False, f"http={http_status} body={body[:200]}"
    if not body.strip():
        return True, "ok"
    try:
        data = json.loads(body)
    except ValueError:
        return True, "ok"
    code = data.get("code", data.get("StatusCode"))
    if code == 0:
        return True, "ok"
    return False, f"code={code} msg={data.get('msg') or data.get('StatusMessage')}"


def post_to_feishu(webhook: str, message: dict, timeout: float = FEISHU_TIMEOUT_SECONDS) -> tuple[bool, bool, str]:
    """发送到飞书机器人，返回 (是否成功, 是否值得重试, 摘要)。

    - 网络异常 / 超时 / 5xx：值得重试（调用方返回 502，由 Alertmanager 按 group_interval 重发）
    - 飞书业务错误（HTTP 200 但 code!=0，如签名失败、关键词不匹配）：重试无意义，只记错误
    """
    request = urllib.request.Request(
        webhook,
        data=json.dumps(message, ensure_ascii=False).encode("utf-8"),
        headers={"Content-Type": "application/json; charset=utf-8"},
        method="POST",
    )
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            body = response.read().decode("utf-8", errors="replace")
            ok, detail = _feishu_response_ok(response.status, body)
            return ok, (not ok and response.status >= 500), detail
    except urllib.error.HTTPError as exc:
        body = ""
        try:
            body = exc.read().decode("utf-8", errors="replace")
        except Exception:  # noqa: BLE001 - 读取错误体失败不影响错误判定
            pass
        return False, exc.code >= 500, f"http={exc.code} body={body[:200]}"
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        return False, True, f"network error: {exc}"


class RelayHandler(BaseHTTPRequestHandler):
    server_version = "yushou-alert-relay"

    def _send(self, code: int, body: bytes = b"", content_type: str = "text/plain; charset=utf-8") -> None:
        self.send_response(code)
        if code != 204:
            self.send_header("Content-Type", content_type)
            self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        if body:
            self.wfile.write(body)

    def do_GET(self) -> None:  # noqa: N802 - BaseHTTPRequestHandler 约定的方法名
        if self.path == "/healthz":
            self._send(200, b"ok")
        else:
            self._send(404, b"not found")

    def do_POST(self) -> None:  # noqa: N802
        if self.path != "/webhook":
            self._send(404, b"not found")
            return
        try:
            length = int(self.headers.get("Content-Length") or 0)
        except ValueError:
            length = 0
        if length <= 0 or length > MAX_BODY_BYTES:
            self._send(400, b"bad body")
            return
        raw = self.rfile.read(length)
        try:
            payload = json.loads(raw)
        except ValueError:
            self._send(400, b"invalid json")
            return
        if not isinstance(payload, dict):
            self._send(400, b"invalid payload")
            return
        status = str(payload.get("status") or "firing")
        alerts = payload.get("alerts") or []
        webhook = os.environ.get("FEISHU_ALERT_WEBHOOK", "").strip()
        secret = os.environ.get("FEISHU_ALERT_SECRET", "").strip()
        keyword = os.environ.get("FEISHU_ALERT_KEYWORD", DEFAULT_KEYWORD).strip()
        if not webhook:
            LOG.info(
                "FEISHU_ALERT_WEBHOOK 未配置，跳过发送：status=%s alerts=%d receiver=%s",
                status,
                len(alerts),
                payload.get("receiver"),
            )
            self._send(204)
            return
        message = build_feishu_payload(payload, secret=secret, keyword=keyword)
        ok, retryable, detail = post_to_feishu(webhook, message)
        if ok:
            LOG.info("飞书告警已发送：status=%s alerts=%d", status, len(alerts))
            self._send(200, b"ok")
        else:
            LOG.error("飞书告警发送失败（retryable=%s）：status=%s alerts=%d detail=%s", retryable, status, len(alerts), detail)
            self._send(502 if retryable else 200, b"feishu send failed")

    def log_message(self, format: str, *args: Any) -> None:  # noqa: A002 - 覆盖以统一日志格式
        LOG.info("%s - %s", self.address_string(), format % args)


def main() -> None:
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s %(message)s")
    port = int(os.environ.get("RELAY_PORT", "9099"))
    configured = "configured" if os.environ.get("FEISHU_ALERT_WEBHOOK", "").strip() else "MISSING"
    server = ThreadingHTTPServer(("0.0.0.0", port), RelayHandler)
    LOG.info("alert-relay listening on :%d (FEISHU_ALERT_WEBHOOK=%s)", port, configured)
    server.serve_forever()


if __name__ == "__main__":
    main()

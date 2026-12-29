#!/usr/bin/env python3
"""F1 告警通知转发器：Alertmanager Webhook -> 飞书自建应用机器人群消息（Open API 卡片）。

只依赖 Python 标准库；由 docker-compose 的 alert-relay 服务运行，不对外暴露端口。
飞书侧走**企业自建应用机器人**（不是群自定义机器人，无 Webhook / 签名密钥）：
  1) POST {FEISHU_OPEN_API_BASE}/open-apis/auth/v3/tenant_access_token/internal
     用 FEISHU_APP_ID / FEISHU_APP_SECRET 取 tenant_access_token 并缓存（到期前 5 分钟刷新）；
  2) POST {FEISHU_OPEN_API_BASE}/open-apis/im/v1/messages?receive_id_type=chat_id
     发送 msg_type=interactive 的卡片（content 为卡片 JSON 字符串）。
前置条件：应用已开通 im:message:send_as_bot 且版本已发布，应用机器人已被拉入目标群。

环境变量：
  FEISHU_APP_ID / FEISHU_APP_SECRET  自建应用凭据（与 api 共用，A 机 .env 已有）
  FEISHU_ALERT_CHAT_ID               告警目标群 chat_id（oc_xxx）；为空时只记录日志、返回 204
  FEISHU_ALERT_KEYWORD               卡片标题前缀关键词（默认"御助手告警"，便于群内搜索）
  FEISHU_OPEN_API_BASE               开放平台地址，默认 https://open.feishu.cn（测试/代理可覆盖）
  RELAY_PORT                         监听端口，默认 9099

命令行辅助：
  python relay.py --list-chats        列出应用机器人所在的群（chat_id + 群名），用于填写 FEISHU_ALERT_CHAT_ID
"""
from __future__ import annotations

import json
import logging
import os
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any

LOG = logging.getLogger("alert-relay")

MAX_BODY_BYTES = 1024 * 1024
MAX_ALERTS_IN_CARD = 10
MAX_TEXT_PER_FIELD = 300
DEFAULT_KEYWORD = "御助手告警"
DEFAULT_API_BASE = "https://open.feishu.cn"
FEISHU_TIMEOUT_SECONDS = 5.0
TOKEN_REFRESH_MARGIN_SECONDS = 300
# tenant_access_token 无效 / 过期：刷新 token 后重试一次
TOKEN_INVALID_CODES = {99991663, 99991668}


class FeishuCallError(Exception):
    """飞书调用失败。retryable=网络/5xx（交给 Alertmanager 重发）；否则为业务错误（只记日志）。"""

    def __init__(self, detail: str, *, retryable: bool = False, code: int | None = None) -> None:
        super().__init__(detail)
        self.detail = detail
        self.retryable = retryable
        self.code = code


def _truncate(text: Any, limit: int = MAX_TEXT_PER_FIELD) -> str:
    value = str(text or "").strip()
    return value if len(value) <= limit else value[: limit - 1] + "…"


def build_feishu_card(payload: dict, keyword: str = "") -> dict:
    """把 Alertmanager webhook payload（v4）转换为飞书卡片对象（im/v1/messages 的 content）。"""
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
        "config": {"wide_screen_mode": True},
        "header": {
            "template": "green" if resolved else "red",
            "title": {"tag": "plain_text", "content": header[:120]},
        },
        "elements": elements,
    }


def build_open_api_body(payload: dict, chat_id: str, keyword: str = "") -> dict:
    """构造 im/v1/messages 请求体：卡片对象序列化为字符串放入 content。"""
    card = build_feishu_card(payload, keyword=keyword)
    return {
        "receive_id": chat_id,
        "msg_type": "interactive",
        "content": json.dumps(card, ensure_ascii=False),
    }


class FeishuClient:
    """飞书开放平台最小客户端：tenant_access_token（缓存/刷新）+ 发群卡片 + 列出机器人所在群。"""

    def __init__(
        self,
        api_base: str,
        app_id: str,
        app_secret: str,
        timeout: float = FEISHU_TIMEOUT_SECONDS,
    ) -> None:
        self._api_base = (api_base or DEFAULT_API_BASE).rstrip("/")
        self._app_id = app_id
        self._app_secret = app_secret
        self._timeout = timeout
        self._token: str | None = None
        self._token_expiry = 0.0
        self._lock = threading.Lock()

    def _request_json(self, request: urllib.request.Request) -> dict:
        try:
            with urllib.request.urlopen(request, timeout=self._timeout) as response:
                body = response.read().decode("utf-8", errors="replace")
        except urllib.error.HTTPError as exc:
            error_body = ""
            try:
                error_body = exc.read().decode("utf-8", errors="replace")
            except Exception:  # noqa: BLE001 - 读取错误体失败不影响错误判定
                pass
            if exc.code >= 500:
                raise FeishuCallError(f"http={exc.code} body={error_body[:200]}", retryable=True) from exc
            try:
                return json.loads(error_body)
            except ValueError as parse_error:
                raise FeishuCallError(
                    f"http={exc.code} body={error_body[:200]}", retryable=False
                ) from parse_error
        except (urllib.error.URLError, TimeoutError, OSError) as exc:
            raise FeishuCallError(f"network error: {exc}", retryable=True) from exc
        try:
            data = json.loads(body)
        except ValueError as exc:
            raise FeishuCallError(f"non-json response: {body[:200]}", retryable=False) from exc
        if not isinstance(data, dict):
            raise FeishuCallError(f"unexpected response: {body[:200]}", retryable=False)
        return data

    def tenant_token(self, force_refresh: bool = False) -> str:
        with self._lock:
            now = time.time()
            if not force_refresh and self._token and now < self._token_expiry:
                return self._token
            url = f"{self._api_base}/open-apis/auth/v3/tenant_access_token/internal"
            body = json.dumps({"app_id": self._app_id, "app_secret": self._app_secret}).encode("utf-8")
            request = urllib.request.Request(
                url,
                data=body,
                headers={"Content-Type": "application/json; charset=utf-8"},
                method="POST",
            )
            result = self._request_json(request)
            token = result.get("tenant_access_token")
            if result.get("code") != 0 or not token:
                raise FeishuCallError(
                    f"tenant_access_token failed: code={result.get('code')} msg={result.get('msg')}",
                    retryable=False,
                    code=result.get("code") if isinstance(result.get("code"), int) else None,
                )
            try:
                expire = int(result.get("expire") or 7200)
            except (TypeError, ValueError):
                expire = 7200
            self._token = str(token)
            self._token_expiry = now + max(expire - TOKEN_REFRESH_MARGIN_SECONDS, 60)
            return self._token

    def send_card(self, chat_id: str, payload: dict, keyword: str = "") -> str:
        """发送告警卡片到群；token 失效时自动刷新并重试一次。返回 message_id。"""
        query = urllib.parse.urlencode({"receive_id_type": "chat_id"})
        url = f"{self._api_base}/open-apis/im/v1/messages?{query}"
        body = json.dumps(build_open_api_body(payload, chat_id, keyword), ensure_ascii=False).encode("utf-8")
        for attempt in range(2):
            token = self.tenant_token(force_refresh=attempt > 0)
            request = urllib.request.Request(
                url,
                data=body,
                headers={
                    "Content-Type": "application/json; charset=utf-8",
                    "Authorization": f"Bearer {token}",
                },
                method="POST",
            )
            result = self._request_json(request)
            code = result.get("code")
            if code == 0:
                data = result.get("data") or {}
                return str(data.get("message_id") or "")
            if code in TOKEN_INVALID_CODES and attempt == 0:
                LOG.info("tenant_access_token 失效（code=%s），刷新后重试一次", code)
                continue
            raise FeishuCallError(
                f"send failed: code={code} msg={result.get('msg')}",
                retryable=False,
                code=code if isinstance(code, int) else None,
            )
        raise FeishuCallError("send failed after token refresh", retryable=False)

    def list_chats(self) -> list[dict]:
        """列出应用机器人所在的群（用于找值班群 chat_id）。需要 im:chat:readonly。"""
        token = self.tenant_token()
        url = f"{self._api_base}/open-apis/im/v1/chats?page_size=50"
        request = urllib.request.Request(url, headers={"Authorization": f"Bearer {token}"}, method="GET")
        result = self._request_json(request)
        if result.get("code") in TOKEN_INVALID_CODES:
            token = self.tenant_token(force_refresh=True)
            request = urllib.request.Request(url, headers={"Authorization": f"Bearer {token}"}, method="GET")
            result = self._request_json(request)
        if result.get("code") != 0:
            raise FeishuCallError(f"list chats failed: code={result.get('code')} msg={result.get('msg')}")
        data = result.get("data") or {}
        items = data.get("items") or []
        return [item for item in items if isinstance(item, dict)]


def create_server(
    port: int,
    *,
    client: FeishuClient | None = None,
    chat_id: str = "",
    keyword: str = DEFAULT_KEYWORD,
) -> ThreadingHTTPServer:
    server = ThreadingHTTPServer(("0.0.0.0", port), RelayHandler)
    server.feishu_client = client  # type: ignore[attr-defined]
    server.alert_chat_id = chat_id  # type: ignore[attr-defined]
    server.alert_keyword = keyword  # type: ignore[attr-defined]
    return server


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
        client: FeishuClient | None = getattr(self.server, "feishu_client", None)
        chat_id: str = getattr(self.server, "alert_chat_id", "")
        keyword: str = getattr(self.server, "alert_keyword", DEFAULT_KEYWORD)
        if client is None or not chat_id:
            LOG.info(
                "FEISHU_APP_ID / FEISHU_APP_SECRET / FEISHU_ALERT_CHAT_ID 未配置完整，跳过发送："
                "status=%s alerts=%d receiver=%s",
                status,
                len(alerts),
                payload.get("receiver"),
            )
            self._send(204)
            return
        try:
            message_id = client.send_card(chat_id, payload, keyword)
        except FeishuCallError as exc:
            LOG.error(
                "飞书告警发送失败（retryable=%s）：status=%s alerts=%d detail=%s",
                exc.retryable,
                status,
                len(alerts),
                exc.detail,
            )
            self._send(502 if exc.retryable else 200, b"feishu send failed")
            return
        LOG.info("飞书告警已发送：status=%s alerts=%d message_id=%s", status, len(alerts), message_id)
        self._send(200, b"ok")

    def log_message(self, format: str, *args: Any) -> None:  # noqa: A002 - 覆盖以统一日志格式
        LOG.info("%s - %s", self.address_string(), format % args)


def _build_client_from_env() -> FeishuClient | None:
    app_id = os.environ.get("FEISHU_APP_ID", "").strip()
    app_secret = os.environ.get("FEISHU_APP_SECRET", "").strip()
    if not app_id or not app_secret:
        return None
    api_base = os.environ.get("FEISHU_OPEN_API_BASE", DEFAULT_API_BASE).strip() or DEFAULT_API_BASE
    return FeishuClient(api_base, app_id, app_secret)


def _run_list_chats() -> int:
    client = _build_client_from_env()
    if client is None:
        print("FEISHU_APP_ID / FEISHU_APP_SECRET 未配置", file=sys.stderr)
        return 1
    try:
        items = client.list_chats()
    except FeishuCallError as exc:
        print(f"列出群失败：{exc.detail}", file=sys.stderr)
        return 1
    if not items:
        print("应用机器人尚未加入任何群（请先把御助手应用机器人拉进目标群）")
        return 0
    for item in items:
        print(f"{item.get('chat_id', '')}\t{item.get('name', '')}")
    return 0


def main() -> None:
    if "--list-chats" in sys.argv[1:]:
        sys.exit(_run_list_chats())
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s %(message)s")
    port = int(os.environ.get("RELAY_PORT", "9099"))
    chat_id = os.environ.get("FEISHU_ALERT_CHAT_ID", "").strip()
    keyword = os.environ.get("FEISHU_ALERT_KEYWORD", DEFAULT_KEYWORD).strip()
    client = _build_client_from_env()
    server = create_server(port, client=client, chat_id=chat_id, keyword=keyword)
    LOG.info(
        "alert-relay listening on :%d (FEISHU_APP_ID/SECRET=%s, FEISHU_ALERT_CHAT_ID=%s)",
        port,
        "configured" if client else "MISSING",
        "configured" if chat_id else "MISSING",
    )
    server.serve_forever()


if __name__ == "__main__":
    main()

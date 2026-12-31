"""Optional Overtone Yandex ID broker. No Music credentials or server-side accounts."""
import json
import os
import secrets
from http.client import HTTPSConnection
from threading import Lock
from time import monotonic
from urllib.parse import urlencode


def request(host, path, form=None, token=None):
    connection = HTTPSConnection(host, timeout=7)
    try:
        if form is not None:
            connection.request("POST", path, urlencode(form),
                               {"Content-Type": "application/x-www-form-urlencoded"})
        else:
            connection.request("GET", path, headers={"Authorization": "OAuth " + token})
        result = connection.getresponse()
        if result.status not in (200, 400):
            raise OSError("Provider error")
        return json.loads(result.read(32768))
    finally:
        connection.close()


class DeviceBroker:
    def __init__(self, client, secret, call=request, clock=monotonic):
        self.client, self.secret = client, secret
        self.call, self.clock = call, clock
        self.sessions, self.lock = {}, Lock()

    def handle(self, action, handle=None):
        with self.lock:
            now = self.clock()
            self.sessions = {key: value for key, value in self.sessions.items() if value[1] > now}
            if action == "start":
                if len(self.sessions) >= 128:
                    return {"status": "busy"}
                data = self.call("oauth.yandex.ru", "/device/code", {
                    "client_id": self.client, "scope": "login:info",
                    "device_name": "Overtone Android", "device_id": secrets.token_hex(16)})
                interval = max(1, int(data.get("interval", 5)))
                ttl = min(600, int(data["expires_in"]))
                key = secrets.token_urlsafe(32)
                self.sessions[key] = (data["device_code"], now + ttl, now + interval, interval)
                return dict(user_code=data["user_code"], handle=key, interval=interval, expires_in=ttl)
            if action != "poll" or not isinstance(handle, str) or handle not in self.sessions:
                return {"status": "expired"}
            code, expiry, after, interval = self.sessions[handle]
            if now < after:
                return {"status": "pending"}
            self.sessions[handle] = (code, expiry, now + interval, interval)
            result = self.call("oauth.yandex.ru", "/token", {
                "grant_type": "device_code", "code": code,
                "client_id": self.client, "client_secret": self.secret})
            error = result.get("error")
            if error == "authorization_pending":
                return {"status": "pending"}
            if error == "slow_down":
                self.sessions[handle] = (code, expiry, now + interval + 5, interval + 5)
                return {"status": "slow_down"}
            del self.sessions[handle]
            if error or not result.get("access_token"):
                return {"status": "expired" if error in ("invalid_grant", "expired_token") else "denied"}
            profile = self.call("login.yandex.ru", "/info?format=json", token=result["access_token"])
            name = profile.get("display_name") or profile.get("login")
            if not name or self.clock() >= expiry:
                return {"status": "expired"}
            return {"status": "ok", "display_name": name[:80]}

    def __call__(self, env, start_response):
        status, response = "400 Bad Request", {}
        try:
            path = env["PATH_INFO"]
            size = int(env.get("CONTENT_LENGTH") or "0")
            if (env["REQUEST_METHOD"] == "POST" and 0 < size <= 512 and
                    env.get("CONTENT_TYPE", "").split(";")[0] == "application/json" and
                    path in ("/v1/device/start", "/v1/device/poll")):
                payload = json.loads(env["wsgi.input"].read(size))
                response = self.handle(path.split("/")[-1], payload.get("handle"))
                status = "200 OK"
        except Exception:
            # Never include upstream messages, codes or credentials in the response.
            status = "502 Bad Gateway"
        start_response(status, [("Content-Type", "application/json"), ("Cache-Control", "no-store")])
        return [json.dumps(response).encode()]


if __name__ == "__main__":
    from wsgiref.simple_server import make_server
    app = DeviceBroker(os.environ["YANDEX_CLIENT_ID"], os.environ["YANDEX_CLIENT_SECRET"])
    make_server("127.0.0.1", 8090, app).serve_forever()

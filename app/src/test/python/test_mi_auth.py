"""Запуск: pip install -r app/requirements.txt && python -m unittest discover app/src/test/python"""
import json
import pathlib
import sys
import time
import unittest
from unittest import mock

import requests

sys.path.insert(0, str(pathlib.Path(__file__).parents[2] / "main" / "python"))
import mi_auth  # noqa: E402


class FakeNet:
    """Відповідає замість мережі й запам'ятовує, що справді пішло б назовні."""

    def __init__(self, answers):
        self.answers = answers
        self.sent = []

    def __call__(self, adapter, request, **kwargs):
        self.sent.append((request.url, request.headers.get("Cookie", "")))
        status, headers, body = self.answers.get(request.url, (200, {}, b"{}"))
        response = requests.Response()
        response.status_code = status
        response.url = request.url
        response.request = request
        response._content = body
        response.headers.update({k: v for k, v in headers.items() if k != "Set-Cookie"})
        response.raw = mock.Mock(_original_response=None)
        response.raw.headers = {}
        return response


def run(answers, action):
    net = FakeNet(answers)
    with mock.patch.object(requests.adapters.HTTPAdapter, "send", lambda self, request, **kw: net(self, request, **kw)):
        action()
    return net.sent


class CookieGuardTest(unittest.TestCase):
    def client(self):
        client = mi_auth._new_client()
        client.cookies.set("passToken", "secret")
        return client

    def test_only_xiaomi_hosts_are_trusted(self):
        for host in ("account.xiaomi.com", "sgp-api.buy.mi.com", "unlock.update.intl.miui.com", "MI.COM"):
            self.assertTrue(mi_auth._is_xiaomi(host), host)
        for host in ("evilmi.com", "xiaomi.com.example.org", "example.org", "", None):
            self.assertFalse(mi_auth._is_xiaomi(host), host)

    def test_redirect_away_from_xiaomi_carries_no_cookies(self):
        start = "https://account.xiaomi.com/a"
        sent = run({start: (302, {"Location": "https://example.org/b"}, b"")}, lambda: self.client().get(start))
        self.assertEqual([("https://account.xiaomi.com/a", "passToken=secret"), ("https://example.org/b", "")], sent)

    def test_redirect_within_xiaomi_keeps_cookies(self):
        start = "https://account.xiaomi.com/a"
        sent = run({start: (302, {"Location": "https://sgp-api.buy.mi.com/sts"}, b"")}, lambda: self.client().get(start))
        self.assertEqual("passToken=secret", sent[1][1])

    def test_plain_http_is_upgraded(self):
        sent = run({}, lambda: self.client().get("http://account.xiaomi.com/a?x=1"))
        self.assertEqual([("https://account.xiaomi.com/a?x=1", "passToken=secret")], sent)


class RefreshTest(unittest.TestCase):
    saved = '{"deviceId": "d", "passToken": "p", "userId": "1"}'

    def refresh(self, answer):
        with mock.patch.object(mi_auth, "_service_login", return_value=(answer, None, "", [])):
            return json.loads(mi_auth.refresh("18n_bbs_global", self.saved))

    def test_only_a_rejected_pass_token_asks_to_sign_in_again(self):
        self.assertEqual((False, True), tuple(map(self.refresh({"code": 70016}).get, ("ok", "refused"))))
        self.assertFalse(self.refresh({"code": 500})["refused"])
        self.assertFalse(self.refresh(None)["refused"])


class TokenExpiryTest(unittest.TestCase):
    def test_named_by_the_server(self):
        jar = requests.cookies.RequestsCookieJar()
        jar.set("new_bbs_serviceToken", "t", expires=int(time.time()) + 100)
        jar.set("other", "t", expires=int(time.time()) + 9_999)
        self.assertAlmostEqual(time.time() + 100, mi_auth._token_expiry(jar), delta=2)

    def test_unknown(self):
        jar = requests.cookies.RequestsCookieJar()
        jar.set("serviceToken", "t")
        self.assertEqual(0, mi_auth._token_expiry(jar))


class QrTest(unittest.TestCase):
    def test_square_with_quiet_zone(self):
        rows = __import__("json").loads(mi_auth.qr_matrix("https://account.xiaomi.com/login?x=1"))["rows"]
        self.assertTrue(all(len(row) == len(rows) for row in rows))
        self.assertNotIn("1", rows[0] + rows[1])
        self.assertTrue(rows[2].startswith("001111111"))


if __name__ == "__main__":
    unittest.main()

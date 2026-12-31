import unittest
from unittest.mock import Mock
from broker import DeviceBroker


class LoginTest(unittest.TestCase):
    def setUp(self):
        self.now = 0
        self.call = Mock(side_effect=[
            dict(user_code="123456", device_code="private", expires_in=60, interval=5),
            dict(error="authorization_pending"), dict(error="slow_down"),
            dict(access_token="private"), dict(display_name="Саша")])
        self.app = DeviceBroker("test", "test", self.call, lambda: self.now)
        data = self.app.handle("start")
        self.assertNotIn("device_code", data)
        self.key = data["handle"]

    def test_device_grant(self):
        for when, state in [(1, "pending"), (5, "pending"), (10, "slow_down"), (15, "pending")]:
            self.now = when
            self.assertEqual(self.app.handle("poll", self.key)["status"], state)
        self.now = 21
        self.assertEqual(self.app.handle("poll", self.key), dict(status="ok", display_name="Саша"))
        self.assertEqual(self.app.handle("poll", self.key)["status"], "expired")

    def test_expiry(self):
        self.now = 60
        self.assertEqual(self.app.handle("poll", self.key)["status"], "expired")
        self.assertEqual(self.call.call_count, 1)

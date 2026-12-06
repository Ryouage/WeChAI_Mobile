"""Host-side checks for the device E2E runner. All ADB and App HTTP calls are simulated."""
import copy
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch
import urllib.request
import xml.etree.ElementTree as ET

from tools import e2e_test

ROOT = Path(__file__).resolve().parents[2]
TOKEN = "fixture-local-token"
ARGS = [
    "e2e_test.py", "--serial", "FIXTURE-ONLY", "--user", "110",
    "--device-bridge-port", "18776", "--host-bridge-port", "28776",
    "--device-llm-port", "19091", "--host-llm-port", "29091",
]
BLANK_SETTINGS = {
    "bridge": {"port": 18776, "authEnabled": True, "token": TOKEN},
    "provider": {},
    "vision": {"provider": {}},
    "asr": {"provider": {}},
    "search": {},
    "agent": {},
    "triggers": {},
    "modelProfiles": [],
}
EMPTY_STATS = {
    "messages": 0, "memories": 0, "contacts": 0, "replies_today": 0, "persona_version": 1,
}
FORWARD = ("forward", "--no-rebind", "tcp:28776", "tcp:18776")
REVERSE = ("reverse", "--no-rebind", "tcp:19091", "tcp:29091")
REMOVE_FORWARD = ("forward", "--remove", "tcp:28776")
REMOVE_REVERSE = ("reverse", "--remove", "tcp:19091")


class FirstSettingsWrite(Exception):
    """Stop the simulated run at the first write, after all preflight checks."""


class IsolationTests(unittest.TestCase):
    def setUp(self):
        settings_patch = patch.multiple(
            e2e_test, passed=0, failed=[], SERIAL="", USER_ID=0, TOKEN="", BRIDGE="",
            BRIDGE_PORT=0, FORWARD_PORT=0, LLM_PORT=0, PLUGIN_VERSION="",
        )
        settings_patch.start()
        self.addCleanup(settings_patch.stop)
        self.adb_calls = []
        self.http_calls = []
        self.settings = copy.deepcopy(BLANK_SETTINGS)
        self.stats = EMPTY_STATS.copy()
        self.packages = "package:com.wechatai.app\n"
        self.accepts_wrong_token = False
        self.mapping_conflict = None
        self.settings_changed = False
        self.settings_reads = 0
        self.mock_started = False
        self.mock_stopped = False
        self.mock_ready = True

    def fake_adb(self, *args):
        self.adb_calls.append(args)
        if args == ("shell", "pm", "list", "packages", "--user", "110"):
            stdout = self.packages
        elif args == ("shell", "am", "start", "--user", "110", "-W", "-n",
                      "com.wechatai.app/.ui.MainActivity"):
            stdout = ""
        elif args == ("shell", "run-as", "com.wechatai.app", "--user", "110",
                      "cat", "shared_prefs/wechatai_settings.xml"):
            self.settings_reads += 1
            settings = self.settings
            if self.settings_changed and self.settings_reads > 1:
                settings = {**settings, "paused": True}
            tree = ET.Element("map")
            ET.SubElement(tree, "string", name="settings_json").text = json.dumps(settings)
            stdout = ET.tostring(tree, encoding="unicode")
        elif args in (FORWARD, REVERSE, REMOVE_FORWARD, REMOVE_REVERSE):
            stdout = ""
        else:
            self.fail(f"Unexpected ADB call: {args}")
        return SimpleNamespace(returncode=int(args == self.mapping_conflict), stdout=stdout, stderr="")

    def fake_http(self, method, path, body=None, token=None, timeout=None):
        self.http_calls.append((method, path))
        if method == "POST":
            self.assertEqual(path, "/v1/debug/settings")
            self.assertEqual(token, TOKEN)
            self.assertEqual(body["provider"]["baseUrl"], "http://127.0.0.1:19091/v1")
            self.assertEqual(body["bridge"]["port"], 18776)
            raise FirstSettingsWrite
        self.assertEqual(method, "GET")
        if path == "/v1/ping":
            if token == TOKEN or token == "wrong-token" and self.accepts_wrong_token:
                return 200, {"ok": True}
            return 401, {}
        self.assertEqual(path, "/v1/debug/state")
        self.assertEqual(token, TOKEN)
        return 200, {
            "ok": True,
            "stats": self.stats,
            **{field: [] for field in ("attitudes", "summaries", "memories", "tool_audit", "evolutions")},
        }

    def fake_mock_process(self, args, **kwargs):
        self.assertEqual(Path(args[1]), ROOT / "tools" / "mock_llm.py")
        self.assertEqual(args[-1], "29091")
        self.assertEqual(kwargs["env"]["WCAI_MOCK_BIND"], "127.0.0.1")
        self.mock_started = True
        if self.mock_ready:
            Path(kwargs["env"]["WCAI_MOCK_READY"]).touch()
        return SimpleNamespace(
            poll=lambda: None if self.mock_ready else 1,
            terminate=lambda: setattr(self, "mock_stopped", True),
            wait=lambda timeout: 0,
        )

    def run_fixture(self, error, message="", argv=ARGS):
        with (
            patch.object(e2e_test, "adb", self.fake_adb),
            patch.object(e2e_test, "http", self.fake_http),
            patch.object(e2e_test.HTTP_OPENER, "open", side_effect=AssertionError("Unexpected HTTP")),
            patch.object(subprocess, "run", side_effect=AssertionError("Unexpected subprocess")),
            patch.object(subprocess, "Popen", self.fake_mock_process),
            patch.object(sys, "argv", argv),
            patch("sys.stdout"),
            patch("sys.stderr"),
        ):
            with self.assertRaisesRegex(error, message):
                e2e_test.main()
        if error is not FirstSettingsWrite:
            self.assertFalse(any(method == "POST" for method, _ in self.http_calls))

    def test_owner_rejected_before_adb(self):
        argv = ARGS.copy()
        argv[argv.index("--user") + 1] = "0"
        self.run_fixture(SystemExit, "^2$", argv)
        self.assertEqual(self.adb_calls, [])

    def test_wechat_user_rejected_before_launch(self):
        self.packages += "package:com.tencent.mm\n"
        self.run_fixture(RuntimeError, "目标用户已安装微信")
        self.assertEqual(len(self.adb_calls), 1)

    def test_app_missing_rejected_before_launch(self):
        self.packages = ""
        self.run_fixture(RuntimeError, "无法确认目标用户已安装测试 App")
        self.assertEqual(len(self.adb_calls), 1)

    def test_existing_persona_or_credentials_stop_before_mapping(self):
        cases = (
            {"agent": {"basePersona": "fixture persona"}},
            {"vision": {"provider": {"apiKey": "fixture-only"}}},
            {"modelProfiles": [{"name": "fixture profile"}]},
            {"setupCompleted": True},
        )
        for settings in cases:
            with self.subTest(settings=settings):
                self.settings = {**BLANK_SETTINGS, **settings}
                self.run_fixture(RuntimeError, "检测到已有设置")
        self.assertNotIn(FORWARD, self.adb_calls)

    def test_nonempty_history_is_rejected(self):
        self.stats["messages"] = 1
        self.run_fixture(RuntimeError, "无法确认 App 资料为空")
        self.assertEqual(self.adb_calls[-1], REMOVE_FORWARD)
        self.assertFalse(self.mock_started)

    def test_missing_stats_key_fails_closed(self):
        del self.stats["messages"]
        self.run_fixture(RuntimeError, "无法确认 App 资料为空")
        self.assertEqual(self.adb_calls[-1], REMOVE_FORWARD)

    def test_forward_collision_keeps_existing_mapping(self):
        self.mapping_conflict = FORWARD
        self.run_fixture(RuntimeError, "无法申请专用 adb forward")
        self.assertEqual(self.adb_calls[-1], FORWARD)
        self.assertNotIn(REMOVE_FORWARD, self.adb_calls)

    def test_auth_failure_stops_before_mock_and_write(self):
        self.accepts_wrong_token = True
        self.run_fixture(RuntimeError, "桥接未拒绝错误令牌")
        self.assertEqual(self.adb_calls[-1], REMOVE_FORWARD)
        self.assertFalse(self.mock_started)

    def test_mock_failure_does_not_allocate_reverse(self):
        self.mock_ready = False
        self.run_fixture(RuntimeError, "本地 mock 模型未就绪")
        self.assertEqual(self.adb_calls[-1], REMOVE_FORWARD)
        self.assertNotIn(REVERSE, self.adb_calls)
        self.assertTrue(self.mock_stopped)

    def test_reverse_collision_keeps_existing_mapping(self):
        self.mapping_conflict = REVERSE
        self.run_fixture(RuntimeError, "无法申请专用 adb reverse")
        self.assertEqual(self.adb_calls[-2:], [REVERSE, REMOVE_FORWARD])
        self.assertNotIn(REMOVE_REVERSE, self.adb_calls)
        self.assertTrue(self.mock_stopped)

    def test_changed_settings_stop_and_release_both_mappings(self):
        self.settings_changed = True
        self.run_fixture(RuntimeError, "测试准备期间桥接配置已变化")
        self.assertEqual(self.adb_calls[-2:], [REMOVE_REVERSE, REMOVE_FORWARD])
        self.assertTrue(self.mock_stopped)

    def test_clean_profile_reaches_first_write_and_cleans_up_on_failure(self):
        self.run_fixture(FirstSettingsWrite)
        self.assertEqual(self.adb_calls[-2:], [REMOVE_REVERSE, REMOVE_FORWARD])
        self.assertTrue(self.mock_stopped)
        self.assertEqual(self.http_calls.count(("GET", "/v1/debug/state")), 2)

    def test_adb_wrapper_selects_serial_and_avoids_shell(self):
        e2e_test.SERIAL = "FIXTURE-ONLY"
        with patch.object(subprocess, "run") as runner:
            e2e_test.adb(*FORWARD)
        self.assertEqual(runner.call_args.args[0], [e2e_test.ADB, "-s", "FIXTURE-ONLY", *FORWARD])
        self.assertFalse(runner.call_args.kwargs.get("shell", False))


class MockServerTests(unittest.TestCase):
    def test_mock_publishes_readiness_and_rejects_second_bind(self):
        with tempfile.TemporaryDirectory() as directory:
            ready = Path(directory) / "ready"
            env = {
                **os.environ,
                "WCAI_MOCK_BIND": "0.0.0.0",
                "WCAI_MOCK_READY": str(ready),
                "WCAI_MOCK_LOG": str(Path(directory) / "requests.log"),
            }
            command = [sys.executable, str(ROOT / "tools/mock_llm.py")]
            with subprocess.Popen(
                [*command, "0"], stdout=subprocess.PIPE, env=env, text=True, encoding="utf-8",
            ) as mock:
                try:
                    e2e_test.wait_mock(mock, ready)
                    line = mock.stdout.readline()
                    self.assertRegex(line, r"^mock LLM listening on 127\.0\.0\.1:\d+\s*$")
                    port = line.strip().rsplit(":", 1)[1]
                    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
                    with opener.open(f"http://127.0.0.1:{port}/__stats", timeout=3) as response:
                        self.assertEqual(json.load(response)["requests"], 0)
                    other_ready = Path(directory) / "other-ready"
                    second = subprocess.run(
                        [*command, port], capture_output=True, timeout=5,
                        env={**env, "WCAI_MOCK_READY": str(other_ready)},
                    )
                    self.assertNotEqual(second.returncode, 0)
                    self.assertFalse(other_ready.exists())
                finally:
                    e2e_test.stop_mock(mock)

#!/usr/bin/env python3
"""Offline tests for publish_readme-docs.yml: the pending-draft branch, and the pause and
read retries in call().

Run: python3 .github/workflows/tests/publish-readme-docs.test.py

The "Sync pages" script is extracted from the workflow and run unmodified against two local
fake dotCMS servers (authoring and production) and a throwaway git repo whose `origin` is a
local bare repo, so its `git fetch origin main` works offline. Nothing here reaches the network.
"""

import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import threading
import types
import unittest
import urllib.error
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlsplit

ROOT = Path(__file__).resolve().parents[3]
WORKFLOW = ROOT / ".github/workflows/publish_readme-docs.yml"

IDENT = "0000aaaa"
README_PATH = "sdk/README.md"
SOURCE = f"https://github.com/dotCMS/core/blob/main/{README_PATH}"
README = "# Title\n\nCurrent text.\n"
CLEANED = "Current text.\n"  # README after clean(): the first H1 is dropped
DRAFT_TEXT = "UNREVIEWED DRAFT TEXT"


def sync_script():
    """The Python heredoc of the "Sync pages" step, as it ships."""
    workflow = WORKFLOW.read_text()
    step = re.search(
        r"^      - name: Sync pages\n(?:(?!      - ).*\n)*?        run: \|\n"
        r"          python3 - <<'PY'\n((?:          .*\n|\n)+?)          PY\n",
        workflow,
        re.MULTILINE,
    )
    if not step:
        raise AssertionError("Missing the Sync pages heredoc")
    return "\n".join(line[10:] for line in step[1].splitlines()) + "\n"


def version(inode, live, documentation=CLEANED, language=1, source=SOURCE):
    return {"identifier": IDENT, "inode": inode, "live": live, "languageId": language,
            "urlTitle": "sdk-page", "readmeSource": source, "documentation": documentation}


class FakeDotcms:
    """Serves one page. working: the latest version; published: what mode=LIVE returns
    (None: 404); errors / search_errors: how many page reads / searches fail with HTTP 500
    before one succeeds; writes: every request that is not a read."""

    def __init__(self, working=None, published=None, errors=0, search_errors=0):
        self.working, self.published, self.writes = working, published, []
        self.errors, self.search_errors = errors, search_errors
        fake = self

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def reply(self, status, body):
                data = json.dumps(body).encode()
                self.send_response(status)
                self.send_header("Content-Type", "application/json")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)

            def do_GET(self):
                url = urlsplit(self.path)
                query = parse_qs(url.query)
                if url.path == "/api/v1/users/current/":
                    return self.reply(200, {"userId": "ci-user"})
                if url.path == f"/api/v1/content/{IDENT}":
                    if fake.errors:
                        fake.errors -= 1
                        return self.reply(500, {})
                    entity = fake.published if query.get("mode") == ["LIVE"] else fake.working
                    return self.reply(200, {"entity": entity}) if entity else self.reply(404, {})
                self.reply(404, {})

            def do_POST(self):
                length = int(self.headers.get("Content-Length") or 0)
                self.rfile.read(length)
                if self.path == "/api/es/search":
                    if fake.search_errors:
                        fake.search_errors -= 1
                        return self.reply(500, {})
                    return self.reply(200, {"contentlets": [fake.working]})
                fake.writes.append(f"POST {self.path}")
                self.reply(500, {})

            def do_PUT(self):
                fake.writes.append(f"PUT {self.path}")
                self.reply(500, {})

        self.server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.url = f"http://127.0.0.1:{self.server.server_port}"

    def close(self):
        self.server.shutdown()
        self.server.server_close()


def git(*args, cwd):
    subprocess.run(["git", *args], cwd=cwd, check=True, capture_output=True,
                   env=dict(os.environ, GIT_CONFIG_GLOBAL=os.devnull, GIT_CONFIG_NOSYSTEM="1"))


class PendingDraftTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.script = sync_script()
        cls.tmp = tempfile.TemporaryDirectory()
        tmp = Path(cls.tmp.name)
        seed, origin, cls.checkout = tmp / "seed", tmp / "origin.git", tmp / "checkout"
        git("init", "-q", "-b", "main", str(seed), cwd=tmp)
        (seed / README_PATH).parent.mkdir(parents=True)
        (seed / README_PATH).write_text(README)
        git("add", ".", cwd=seed)
        git("-c", "user.name=t", "-c", "user.email=t@example.invalid", "-c", "commit.gpgsign=false",
            "commit", "-q", "-m", "seed", cwd=seed)
        git("clone", "-q", "--bare", str(seed), str(origin), cwd=tmp)
        git("clone", "-q", str(origin), str(cls.checkout), cwd=tmp)

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def run_sync(self, authoring, production):
        summary = Path(self.tmp.name) / "summary.md"
        summary.write_text("")
        env = dict(os.environ, DOTCMS_URL=authoring.url, DOTCMS_TOKEN="authoring-token",
                   PROD_URL=production.url, PROD_TOKEN="production-token", DRY_RUN="",
                   PAGES_FILTER="", GITHUB_STEP_SUMMARY=str(summary),
                   GIT_CONFIG_GLOBAL=os.devnull, GIT_CONFIG_NOSYSTEM="1", NO_PROXY="127.0.0.1")
        try:
            result = subprocess.run([sys.executable, "-"], input=self.script, cwd=self.checkout,
                                    env=env, capture_output=True, text=True, timeout=120)
        finally:
            authoring.close()
            production.close()
        output = result.stdout + result.stderr + summary.read_text()
        # A pending draft is never written, and its text never reaches the public log or summary.
        self.assertEqual(authoring.writes, [])
        self.assertEqual(production.writes, [])
        self.assertNotIn(DRAFT_TEXT, output)
        return result.returncode, output

    def draft_case(self, published, on_production="same"):
        """A page whose working version is a draft; production serves on_production
        ("same": the published version, None: not on production)."""
        working = version("draft-inode", False, documentation=DRAFT_TEXT)
        production = published if on_production == "same" else on_production
        return self.run_sync(FakeDotcms(working, published), FakeDotcms(production))

    def assert_skipped(self, code, output):
        self.assertEqual(code, 0, output)
        self.assertIn("unchanged; pending draft left alone", output)
        self.assertIn("::warning::sdk-page has a pending draft", output)

    def assert_blocked(self, code, output):
        self.assertEqual(code, 1, output)
        self.assertIn("pending draft blocks an update", output)

    def test_unchanged_readme_skips_the_draft(self):
        self.assert_skipped(*self.draft_case(version("live-inode", True)))

    def test_unchanged_readme_not_on_production_skips_the_draft(self):
        self.assert_skipped(*self.draft_case(version("live-inode", True), on_production=None))

    def test_changed_readme_fails(self):
        self.assert_blocked(*self.draft_case(version("live-inode", True, documentation="Old text.\n")))

    def test_changed_readme_not_on_production_fails(self):
        published = version("live-inode", True, documentation="Old text.\n")
        self.assert_blocked(*self.draft_case(published, on_production=None))

    def test_production_behind_fails(self):
        published = version("live-inode", True)
        behind = version("old-inode", True, documentation="Old text.\n")
        self.assert_blocked(*self.draft_case(published, on_production=behind))

    def test_never_published_fails(self):
        self.assert_blocked(*self.draft_case(None, on_production=None))

    def test_live_read_returning_the_draft_fails(self):
        # mode=LIVE ignored: the server answers with the draft itself (same inode).
        self.assert_blocked(*self.draft_case(version("draft-inode", True)))

    def test_published_version_not_live_fails(self):
        self.assert_blocked(*self.draft_case(version("live-inode", False)))

    def test_fallback_language_fails(self):
        self.assert_blocked(*self.draft_case(version("live-inode", True, language=2)))

    def test_published_version_mapped_to_another_readme_fails(self):
        other = "https://github.com/dotCMS/core/blob/main/other/README.md"
        self.assert_blocked(*self.draft_case(version("live-inode", True, source=other)))

    def test_page_without_a_draft_is_unchanged(self):
        live = version("live-inode", True)
        code, output = self.run_sync(FakeDotcms(live, live), FakeDotcms(live))
        self.assertEqual(code, 0, output)
        self.assertRegex(output, r"sdk-page\s+unchanged\n")

    def test_production_server_error_is_retried(self):
        live = version("live-inode", True)
        code, output = self.run_sync(FakeDotcms(live, live), FakeDotcms(live, errors=1))
        self.assertEqual(code, 0, output)
        self.assertRegex(output, r"sdk-page\s+unchanged\n")

    def test_page_search_server_error_is_retried(self):
        live = version("live-inode", True)
        code, output = self.run_sync(FakeDotcms(live, live, search_errors=1), FakeDotcms(live))
        self.assertEqual(code, 0, output)
        self.assertRegex(output, r"sdk-page\s+unchanged\n")


class ScriptedServer:
    """Answers requests in order with the given HTTP statuses; "drop" closes the connection
    without an answer. methods: the method of every request received."""

    def __init__(self, responses):
        self.responses, self.methods = list(responses), []
        fake = self

        class Handler(BaseHTTPRequestHandler):
            def log_message(self, *args):
                pass

            def answer(self):
                self.rfile.read(int(self.headers.get("Content-Length") or 0))
                fake.methods.append(self.command)
                response = fake.responses.pop(0)
                if response == "drop":
                    self.close_connection = True
                    return
                data = json.dumps({"ok": response == 200}).encode()
                self.send_response(response)
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)

            do_GET = do_POST = do_PUT = answer

        self.server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.url = f"http://127.0.0.1:{self.server.server_port}"

    def close(self):
        self.server.shutdown()
        self.server.server_close()


class CallTests(unittest.TestCase):
    """call() as it ships, with its pauses recorded instead of slept."""

    def call(self, responses, method="GET", **kwargs):
        server = ScriptedServer(responses)
        self.addCleanup(server.close)
        script = sync_script()
        source = script[script.index("REQUEST_PAUSE = "):script.index("class PushStalled")]
        self.sleeps = []
        namespace = {"json": json, "urllib": urllib, "time": types.SimpleNamespace(sleep=self.sleeps.append),
                     "base": server.url, "token": "t", "prod_base": server.url, "prod_token": "t"}
        exec(source, namespace)
        self.server = server
        return namespace["call"](method, "/api/x", **kwargs)

    def test_read_server_errors_are_retried_after_pauses(self):
        status, _ = self.call([500, 502, 200])
        self.assertEqual(status, 200)
        self.assertEqual(self.server.methods, ["GET"] * 3)
        self.assertEqual(self.sleeps, [0.1, 2, 0.1, 5, 0.1])

    def test_read_gives_up_after_two_retries(self):
        status, _ = self.call([500, 500, 500, 200])
        self.assertEqual(status, 500)
        self.assertEqual(len(self.server.methods), 3)

    def test_read_client_errors_are_not_retried(self):
        for code in (401, 404):
            status, _ = self.call([code, 200])
            self.assertEqual(status, code)
            self.assertEqual(len(self.server.methods), 1)
            self.assertEqual(self.sleeps, [0.1])

    def test_read_dropped_connection_is_retried(self):
        status, _ = self.call(["drop", 200])
        self.assertEqual(status, 200)
        self.assertEqual(len(self.server.methods), 2)

    def test_read_dropped_every_time_raises(self):
        with self.assertRaises(OSError):
            self.call(["drop"] * 3)
        self.assertEqual(len(self.server.methods), 3)

    def test_post_marked_as_read_is_retried(self):
        status, _ = self.call([500, 200], method="POST", payload={}, read=True)
        self.assertEqual(status, 200)
        self.assertEqual(self.server.methods, ["POST"] * 2)

    def test_writes_are_never_retried(self):
        for method in ("PUT", "POST"):
            status, _ = self.call([500, 200], method=method, payload={})
            self.assertEqual(status, 500)
            self.assertEqual(self.server.methods, [method])
            with self.assertRaises(OSError):
                self.call(["drop", 200], method=method, payload={})
            self.assertEqual(self.server.methods, [method])


if __name__ == "__main__":
    unittest.main()

"""Exercise the local workflow with real git worktrees and simulated external actions."""
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


class Verification(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.home = Path(tmp.name)
        self.repo = self.home / "project"
        self.repo.mkdir()
        self.log = self.home / "actions"
        self.env = dict(HOME=str(self.home), PATH=f"{self.home}:/usr/bin:/bin",
                        GIT_CONFIG_NOSYSTEM="1", GIT_TERMINAL_PROMPT="0")
        self.git("init", "-b", "main")
        self.git("config", "user.email", "test@example.org")
        self.git("config", "user.name", "Fixture")
        scripts = self.repo / "scripts"
        scripts.mkdir()
        for name in ("verify.py", "full-suite.sh"):
            shutil.copy(Path(__file__).with_name(name), scripts)
        for name in ("test_check_records.py", "test_verify.py"):
            (scripts / name).write_text("pass\n")
        (self.repo / ".gitignore").write_text("build/\nlocal.properties\nharmonic-g7/g7-keys.txt\n")
        (self.repo / "mobile").mkdir()
        (self.repo / "mobile/build.gradle").touch()
        self.tool(self.home / "java", 'echo "fixture JDK" >&2')
        self.tool(self.home / "gh", """
case "$*" in
  *"pr view"*) echo "{\\"headRefOid\\":\\"$PR_HEAD\\",\\"baseRefName\\":\\"main\\",\\"state\\":\\"OPEN\\"}" ;;
  *"pr merge"*) echo "merge $*" >> "$HOME/actions" ;;
  *) exit 9 ;;
esac""")
        self.tool(self.repo / "gradlew", """
echo "gradle $*" >> "$HOME/actions"
[ -z "${FAIL:-}" ] || exit 1
[ -z "${NO_TESTS:-}" ] || exit 0
[ -z "${CHANGE:-}" ] || echo edited >> mobile/code
mkdir -p mobile/build/test-results/testDebugUnitTest mobile/build/outputs/apk/release
echo '<testsuite tests="1" failures="0" errors="0" skipped="0"><testcase name="one"/></testsuite>' > mobile/build/test-results/testDebugUnitTest/TEST-one.xml
git rev-parse HEAD > mobile/build/outputs/apk/release/mobile-release.apk
printf '%s' "${REBUILT:-}" >> mobile/build/outputs/apk/release/mobile-release.apk""")
        self.tool(self.home / "adb", """
[ "$1" = "-s" ] && [ "$2" = "phone" ] || exit 10
shift 2
case "$*" in
  "shell pm path com.harmonichq.android") echo package:/data/base.apk ;;
  "exec-out cat /data/base.apk") cat "$HOME/installed" ;;
  install*) for apk in "$@"; do :; done
            cp "$apk" "$HOME/installed"
            echo install >> "$HOME/actions"
            echo Success ;;
  "shell cmd package compile -m speed -f com.harmonichq.android")
            echo compile >> "$HOME/actions"; echo Success ;;
  *) echo "Unexpected adb $*" >&2; exit 9 ;;
esac""")
        (scripts / "check-records.py").write_text("""
import os
from pathlib import Path
assert os.environ["ANDROID_SERIAL"] == "phone"
log = Path.home() / "actions"
step = "post" if "install" in log.read_text().splitlines() else "pre"
with log.open("a") as f:
    print(step, file=f)
if os.environ.get("BLOCK") == step:
    raise SystemExit(1)
""")
        self.installed = self.home / "installed"
        self.installed.write_bytes(b"unknown")
        self.commit("initial")
        self.git("clone", "--bare", ".", str(self.home / "origin"))
        self.git("remote", "add", "origin", str(self.home / "origin"))
        self.git("fetch", "origin")
        (self.repo / "mobile/code").write_text("new")
        self.commit("change")

    def tool(self, path, body):
        path.write_text("#!/bin/sh\nset -eu\n" + body + "\n")
        path.chmod(0o755)

    def git(self, *args):
        return subprocess.run(["git", *args], cwd=self.repo, env=self.env, check=True,
                              capture_output=True, text=True).stdout.strip()

    def commit(self, message):
        self.git("add", ".")
        self.git("commit", "-m", message)
        self.head = self.git("rev-parse", "HEAD")
        self.env["PR_HEAD"] = self.head

    def command(self, *args, ok=True):
        cmd = ["scripts/full-suite.sh"] if args[0] == "full" else ["python3", "scripts/verify.py"]
        result = subprocess.run(cmd + list(args[1:] if args[0] == "full" else args),
                                cwd=self.repo, env=self.env, capture_output=True, text=True)
        self.assertEqual(result.returncode == 0, ok, result.stdout + result.stderr)
        return result.stdout + result.stderr

    def actions(self):
        return self.log.read_text() if self.log.exists() else ""

    def test_targeted_only_unlocks_reviewed_small_change(self):
        self.command("merge", "42", self.head, "small", ok=False)
        self.command("targeted", ":mobile:testDebugUnitTest", "--tests", "ExampleTest")
        self.command("merge", "42", self.head, "risky", ok=False)
        self.env["PR_HEAD"] = "0" * 40
        self.command("merge", "42", self.head, "small", ok=False)
        self.assertNotIn("merge ", self.actions())
        self.env["PR_HEAD"] = self.head
        self.command("merge", "42", self.head, "small")
        self.assertIn("--match-head-commit " + self.head, self.actions())
        self.assertIn("--tests ExampleTest", self.actions())


    def test_hosted_signing_does_not_produce_a_local_pass(self):
        self.env["GITHUB_ACTIONS"] = "true"
        result = self.command("full", "-DRELEASE_STORE_PASSWORD=dummy")
        self.assertNotIn("dummy", result)
        self.assertIn("-DRELEASE_STORE_PASSWORD=dummy", self.actions())
        del self.env["GITHUB_ACTIONS"]
        self.command("merge", "42", self.head, "risky", ok=False)

    def test_partial_runs_never_count_as_full(self):
        self.command("targeted", "--docs", ok=False)
        self.command("targeted", ":mobile:testDebugUnitTest")
        self.command("targeted", ":mobile:assembleRelease", ok=False)
        self.command("merge", "42", self.head, "small", ok=False)
        self.command("full", "-x", "testDebugUnitTest", ok=False)
        self.command("merge", "42", self.head, "risky", ok=False)
        self.assertNotIn("merge ", self.actions())

    def test_no_tests_and_mid_run_edit_cannot_certify_a_commit(self):
        self.env["NO_TESTS"] = "1"
        self.command("targeted", ":mobile:testDebugUnitTest", ok=False)
        del self.env["NO_TESTS"]
        self.env["CHANGE"] = "1"
        self.command("targeted", ":mobile:testDebugUnitTest", ok=False)
        self.git("restore", "mobile/code")
        self.command("merge", "42", self.head, "small", ok=False)
        self.assertNotIn("merge ", self.actions())

    def test_failed_full_run_blocks_previous_targeted_result(self):
        self.command("targeted", ":mobile:testDebugUnitTest")
        self.env["FAIL"] = "1"
        self.command("full", ok=False)
        self.command("merge", "42", self.head, "small", ok=False)
        self.assertNotIn("merge ", self.actions())

    def test_docs_only_diff(self):
        self.git("mv", "mobile/code", "README.md")
        self.git("add", ".")
        self.git("commit", "--amend", "--no-edit")
        self.env["PR_HEAD"] = self.git("rev-parse", "HEAD")
        self.command("targeted", "--docs")
        self.command("merge", "42", self.env["PR_HEAD"], "small")
        self.assertNotIn("gradle ", self.actions())

    def test_failed_rerun_revokes_full_pass(self):
        self.command("full")
        self.command("merge", "42", self.head, "risky")
        self.env["FAIL"] = "1"
        self.command("full", ok=False)
        self.command("merge", "42", self.head, "risky", ok=False)
        self.assertEqual(self.actions().count("pr merge "), 1)

    def test_local_inputs_and_dirty_tree(self):
        self.command("full")
        change = self.repo / "mobile/code"
        change.write_text("changed")
        self.command("merge", "42", self.head, "risky", ok=False)
        self.git("restore", "mobile/code")
        for path in [self.repo / "local.properties", self.repo / "harmonic-g7/g7-keys.txt",
                     self.home / ".gradle/gradle.properties"]:
            with self.subTest(path=path):
                path.parent.mkdir(exist_ok=True)
                previous = path.read_bytes() if path.exists() else None
                path.write_text("fixture=private")
                self.command("merge", "42", self.head, "risky", ok=False)
                if previous is None:
                    path.unlink()
                else:
                    path.write_bytes(previous)
        self.assertNotIn("merge ", self.actions())

    def keys(self):
        path = self.repo / "harmonic-g7/g7-keys.txt"
        path.parent.mkdir(exist_ok=True)
        path.write_text("made-up, not a key\n")
        return path

    def publish(self):
        self.git("push", "origin", "HEAD:main")

    def install(self, *args, ok=True):
        return self.command("install", "phone", "--approved", self.approval, *args, ok=ok)

    def preview(self):
        output = self.command("install", "phone")
        self.assertIn(self.head, output)
        self.approval = output.split("--approved ")[1].split()[0]

    def resolution(self):
        return ("--resolve", hashlib.sha256(self.installed.read_bytes()).hexdigest())

    def test_identical_squash_in_second_worktree_uses_exact_apk(self):
        self.keys()
        self.command("full")
        tested = self.head
        other = self.home / "combined"
        self.git("worktree", "add", "--detach", str(other), "origin/main")
        self.repo = other
        self.keys()
        self.git("merge", "--squash", tested)
        self.commit("squash")
        self.publish()
        self.preview()
        self.install(ok=False)  # unknown phone build
        self.assertNotIn("install", self.actions())
        result = self.install(*self.resolution())
        self.assertIn(tested[:8], result)
        self.assertIn(self.head[:8], result)
        self.assertEqual(self.installed.read_text().strip(), tested)
        self.assertEqual(self.actions().count("gradle "), 1)
        self.assertIn("pre\ninstall\n", self.actions())
        self.assertIn("compile", self.actions())
        self.assertIn("post", self.actions())
        (other / "mobile/code").write_text("next")
        self.commit("combined change")
        self.publish()
        self.install(ok=False)
        self.command("full")
        self.preview()
        self.install()  # known previous squash, same Android version
        self.assertEqual(self.installed.read_text().strip(), self.head)

    def test_build_without_sensor_keys_is_never_installed(self):
        keys = self.keys()
        self.command("full")
        self.publish()
        self.preview()
        keys.unlink()
        self.command("full")  # same fixture APK, so the approval value still matches
        for args in ((), ("--approved", self.approval, *self.resolution())):
            with self.subTest(args=args):
                refusal = self.command("install", "phone", *args, ok=False)
                self.assertIn("This build has no sensor keys", refusal)
                self.assertNotIn("--approved", refusal)
        self.assertNotIn("install", self.actions())
        self.keys()
        self.command("full")
        self.preview()
        self.install(*self.resolution())
        self.assertIn("install", self.actions())

    def test_wrong_approval_or_corrupt_apk_stops_installation(self):
        self.keys()
        self.command("full")
        self.publish()
        self.preview()
        self.command("install", "phone", "--approved", "0" * 40, *self.resolution(), ok=False)
        self.install("--resolve", "1" * 64, ok=False)
        cache = self.repo / ".git/verification/apks"
        apk, = cache.glob("*.apk")
        apk.write_bytes(b"different")
        self.install(*self.resolution(), ok=False)
        self.assertNotIn("install", self.actions())

    def test_approval_pins_candidate_bytes_and_device(self):
        self.keys()
        self.command("full")
        self.publish()
        self.preview()
        self.assertNotIn("install", self.actions())
        self.install(ok=False)
        self.command("install", "other", "--approved", self.approval, *self.resolution(), ok=False)
        (self.repo / "local.properties").write_text("new=inputs")
        self.env["REBUILT"] = "yes"
        self.command("full")
        self.install(*self.resolution(), ok=False)
        self.assertNotIn("install", self.actions())

    def test_divergent_installed_build_needs_explicit_resolution(self):
        self.keys()
        self.command("full")
        self.installed.write_text(self.head + "\n")
        self.git("switch", "-c", "other", "origin/main")
        (self.repo / "mobile/code").write_text("different change")
        self.commit("other")
        self.publish()
        self.command("full")
        self.preview()
        self.install(ok=False)
        self.assertNotIn("install", self.actions())
        self.install(*self.resolution())
        self.assertEqual(self.installed.read_text().strip(), self.head)

    def test_record_checks_distinguish_pre_and_post_failure(self):
        self.keys()
        self.command("full")
        self.publish()
        self.preview()
        self.env["BLOCK"] = "pre"
        self.install(*self.resolution(), ok=False)
        self.assertNotIn("install", self.actions())
        self.env["BLOCK"] = "post"
        failure = self.install(*self.resolution(), ok=False)
        self.assertIn("installed", failure.lower())
        self.assertEqual(self.installed.read_text().strip(), self.head)


if __name__ == "__main__":
    unittest.main()

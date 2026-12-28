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
if [ "${ANDROID_SERIAL:-}" != "phone" ]; then
  [ "$1" = "-s" ] && [ "$2" = "phone" ] || exit 10
  shift 2
fi
case "$*" in
  "shell pm path com.harmonichq.android") [ ! -e "$HOME/gone" ] || exit 1; echo package:/data/base.apk ;;
  "shell sha256sum /data/base.apk") shasum -a 256 < "$HOME/installed" | sed "s|-|/data/base.apk|" ;;
  # A read that is cut short is no error to `adb exec-out`.
  "exec-out cat /data/base.apk") if [ -e "$HOME/cut" ]; then head -c 5 "$HOME/installed"; else cat "$HOME/installed"; fi ;;
  install*) for apk in "$@"; do :; done
            echo install >> "$HOME/actions"
            case "${INSTALL:-}" in
              refused) echo "adb: failed to install" >&2; exit 1 ;;
              late) cp "$apk" "$HOME/installed"; exit 1 ;;
              late-and-cut) cp "$apk" "$HOME/installed"; touch "$HOME/cut"; exit 1 ;;
              late-and-no-adb) cp "$apk" "$HOME/installed"; rm "$HOME/adb"; exit 1 ;;
              other) echo "a third build" > "$HOME/installed"; exit 1 ;;
              gone) touch "$HOME/gone"; exit 1 ;;
              nothing) echo Success ;;
              *) cp "$apk" "$HOME/installed"; echo Success ;;
            esac ;;
  "shell cmd package compile -m speed -f com.harmonichq.android")
            echo compile >> "$HOME/actions"; printf '%b\\n' "${COMPILE-Success}" ;;
  # What Android answers for a build that is not debuggable: ordinary output, and adb exits 0.
  "exec-out run-as com.harmonichq.android "*) echo "run-as: package not debuggable: com.harmonichq.android" ;;
  *) echo "Unexpected adb $*" >&2; exit 9 ;;
esac""")
        signer = self.home / "sdk/build-tools/36.0.0/apksigner"
        signer.parent.mkdir(parents=True)
        self.tool(signer, """
[ "$1 $2" = "verify --print-certs" ] || exit 9
echo "WARNING: fixture JDK" >&2
if grep -q "not signed" "$3"; then echo "DOES NOT VERIFY" >&2; exit 1; fi
if grep -q "another key" "$3"; then key=b; else key=a; fi
echo "Signer #1 certificate DN: CN=Fixture"
echo "Signer #1 certificate SHA-256 digest: $(printf "%064d" 0 | tr 0 $key)" """)
        older = self.home / "sdk/build-tools/9.0.0/apksigner"
        older.parent.mkdir()
        self.tool(older, "exit 9")
        self.env["ANDROID_HOME"] = str(self.home / "sdk")
        (scripts / "check-records.py").write_text("""
import os
from pathlib import Path
assert os.environ["ANDROID_SERIAL"] == "phone"
log = Path.home() / "actions"
step = "post" if "install" in log.read_text().splitlines() else "pre"
with log.open("a") as f:
    print(step, file=f)
if os.environ.get("BLOCK") == step:
    raise SystemExit(int(os.environ.get("STATUS", 1)))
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

    def run_command(self, *args):
        cmd = ["scripts/full-suite.sh"] if args[0] == "full" else ["python3", "scripts/verify.py"]
        return subprocess.run(cmd + list(args[1:] if args[0] == "full" else args),
                              cwd=self.repo, env=self.env, capture_output=True, text=True)

    def command(self, *args):
        result = self.run_command(*args)
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        return result.stdout + result.stderr

    def refused(self, because, *args):
        """The command fails, and says why: a refusal for another reason is not the one under test."""
        result = self.run_command(*args)
        self.assertNotEqual(result.returncode, 0, result.stdout + result.stderr)
        self.assertIn(because, result.stderr)
        return result.stdout + result.stderr

    def actions(self):
        return self.log.read_text() if self.log.exists() else ""

    def test_targeted_only_unlocks_reviewed_small_change(self):
        self.refused("Run matching checks on the reviewed commit.", "merge", "42", self.head, "small")
        self.command("targeted", ":mobile:testDebugUnitTest", "--tests", "ExampleTest")
        self.refused("Run the full suite on the reviewed commit.", "merge", "42", self.head, "risky")
        self.env["PR_HEAD"] = "0" * 40
        self.refused("Expected the reviewed head of an open PR to main.", "merge", "42", self.head, "small")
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
        self.refused("Run the full suite on the reviewed commit.", "merge", "42", self.head, "risky")

    def test_partial_runs_never_count_as_full(self):
        self.refused("Expected a Markdown-only change.", "targeted", "--docs")
        self.command("targeted", ":mobile:testDebugUnitTest")
        self.refused("Provide explicit module test or picture tasks.", "targeted", ":mobile:assembleRelease")
        self.refused("Run matching checks on the reviewed commit.", "merge", "42", self.head, "small")
        self.refused("Unexpected arguments.", "full", "-x", "testDebugUnitTest")
        self.refused("Run the full suite on the reviewed commit.", "merge", "42", self.head, "risky")
        self.assertNotIn("merge ", self.actions())

    def test_no_tests_and_mid_run_edit_cannot_certify_a_commit(self):
        self.env["NO_TESTS"] = "1"
        self.refused("No tests ran for mobile.", "targeted", ":mobile:testDebugUnitTest")
        del self.env["NO_TESTS"]
        self.env["CHANGE"] = "1"
        self.refused("Commit or remove changes first.", "targeted", ":mobile:testDebugUnitTest")
        self.git("restore", "mobile/code")
        self.refused("Run matching checks on the reviewed commit.", "merge", "42", self.head, "small")
        self.assertNotIn("merge ", self.actions())

    def test_failed_full_run_blocks_previous_targeted_result(self):
        self.command("targeted", ":mobile:testDebugUnitTest")
        self.env["FAIL"] = "1"
        self.refused("Checks failed", "full")
        self.refused("Run matching checks on the reviewed commit.", "merge", "42", self.head, "small")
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
        self.refused("Checks failed", "full")
        self.refused("Run the full suite on the reviewed commit.", "merge", "42", self.head, "risky")
        self.assertEqual(self.actions().count("pr merge "), 1)

    def test_local_inputs_and_dirty_tree(self):
        self.command("full")
        change = self.repo / "mobile/code"
        change.write_text("changed")
        self.refused("Commit or remove changes first.", "merge", "42", self.head, "risky")
        self.git("restore", "mobile/code")
        for path in [self.repo / "local.properties", self.repo / "harmonic-g7/g7-keys.txt",
                     self.home / ".gradle/gradle.properties"]:
            with self.subTest(path=path):
                path.parent.mkdir(exist_ok=True)
                previous = path.read_bytes() if path.exists() else None
                path.write_text("fixture=private")
                self.refused("Run matching checks on the reviewed commit.", "merge", "42", self.head, "risky")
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

    def install(self, *args):
        return self.command("install", "phone", "--approved", self.approval, *args)

    def install_refused(self, because, *args):
        return self.refused(because, "install", "phone", "--approved", self.approval, *args)

    def ready(self):
        """A tested build on main, and its approval value."""
        self.keys()
        self.command("full")
        self.publish()
        self.preview()

    def preview(self):
        output = self.command("install", "phone")
        self.assertIn(self.head, output)
        self.approval = output.split("--approved ")[1].split()[0]

    def resolution(self):
        return ("--resolve", hashlib.sha256(self.installed.read_bytes()).hexdigest())

    def squash_in_second_worktree(self):
        """A tested commit merged as a squash, so main's commit is another with the same tree."""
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
        return tested

    def test_identical_squash_in_second_worktree_uses_exact_apk(self):
        tested = self.squash_in_second_worktree()
        self.install_refused("Reconcile installed APK")  # unknown phone build
        self.assertNotIn("install", self.actions())
        result = self.install(*self.resolution())
        self.assertIn(tested[:8], result)
        self.assertIn(self.head[:8], result)
        self.assertEqual(self.installed.read_text().strip(), tested)
        self.assertEqual(self.actions().count("gradle "), 1)
        self.assertIn("pre\ninstall\n", self.actions())
        self.assertIn("compile", self.actions())
        self.assertIn("post", self.actions())
        (self.repo / "mobile/code").write_text("next")
        self.commit("combined change")
        self.publish()
        self.install_refused("Run the full suite on this tree with these inputs.")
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
                refusal = self.refused("This build has no sensor keys", "install", "phone", *args)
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
        self.refused("Device or build differs from approval.", "install", "phone", "--approved", "0" * 40, *self.resolution())
        self.install_refused("Installed build changed. Reconcile again with Connor.", "--resolve", "1" * 64)
        cache = self.repo / ".git/verification/apks"
        apk, = cache.glob("*.apk")
        apk.write_bytes(b"different")
        self.install_refused("Tested APK changed. Run full suite.", *self.resolution())
        self.assertNotIn("install", self.actions())

    def test_approval_pins_candidate_bytes_and_device(self):
        self.keys()
        self.command("full")
        self.publish()
        self.preview()
        self.assertNotIn("install", self.actions())
        self.install_refused("Reconcile installed APK")
        self.refused("Device or build differs from approval.", "install", "other", "--approved", self.approval, *self.resolution())
        (self.repo / "local.properties").write_text("new=inputs")
        self.env["REBUILT"] = "yes"
        self.command("full")
        self.install_refused("Device or build differs from approval.", *self.resolution())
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
        self.install_refused("Reconcile installed APK")
        self.assertNotIn("install", self.actions())
        self.install(*self.resolution())
        self.assertEqual(self.installed.read_text().strip(), self.head)

    def test_record_checks_distinguish_pre_and_post_failure(self):
        self.ready()
        self.env["BLOCK"] = "pre"
        for status, because in (("1", "The records check found a new gap."), ("2", "The records check could not be made.")):
            self.env["STATUS"] = status
            refusal = self.install_refused(because, *self.resolution())
            self.assertIn("Nothing was installed.", refusal)
        self.assertNotIn("install", self.actions())
        self.env["BLOCK"] = "post"
        for status, because in (("1", "The records check found a new gap."), ("2", "The records check could not be made.")):
            self.log.unlink(missing_ok=True)  # the fake check tells before from after by it
            self.log.touch()
            self.env["STATUS"] = status
            self.assertIn("The phone now holds the new build.", self.install_refused(because, *self.resolution()))
        self.assertEqual(self.installed.read_text().strip(), self.head)

    def test_a_build_whose_records_cannot_be_read_goes_on_and_says_so(self):
        # The real check, and a phone that answers as Android does for a release build.
        shutil.copy(Path(__file__).with_name("check-records.py"), self.repo / "scripts")
        self.commit("the real check")
        self.ready()
        result = self.install(*self.resolution())
        self.assertEqual(self.installed.read_text().strip(), self.head)
        self.assertIn("Records before the update: NOT CHECKED.", result)
        self.assertIn("Records after the update: NOT CHECKED.", result)
        self.assertNotIn("DatabaseError", result)
        self.env["COMPILE"] = "Failure"
        failure = self.install_refused("The speed compilation is not confirmed.")
        self.assertIn("Records before the update: NOT CHECKED. Records after the update: NOT CHECKED.", failure)

    def test_a_whole_install_says_the_records_were_checked(self):
        self.ready()
        result = self.install(*self.resolution())
        self.assertIn("Records before the update: checked. Records after the update: checked.", result)

    def test_a_failed_install_says_what_the_phone_holds(self):
        self.ready()
        for how, holds in (("refused", "The phone still holds the old build."),
                           ("gone", "Cannot tell which build the phone holds"),
                           ("other", "The phone holds another build, neither the old one nor the new one.")):
            with self.subTest(how=how):
                self.installed.write_bytes(b"unknown")
                self.env["INSTALL"] = how
                failure = self.install_refused(holds, *self.resolution())
                self.assertIn("The install failed: adb failed (1).", failure)
                self.assertIn("Never uninstall the app", failure)
                self.assertIn("Records before the update: checked. Records after the update: NOT CHECKED.", failure)
                self.assertNotIn("compile", self.actions())
                (self.home / "gone").unlink(missing_ok=True)

    def test_a_failed_install_that_reached_the_phone_is_still_checked(self):
        self.ready()
        self.env["INSTALL"] = "late"
        failure = self.install_refused("The phone now holds the new build.", *self.resolution())
        self.assertIn("The install failed: adb failed (1).", failure)
        self.assertIn("install\ncompile\npost\n", self.actions())
        del self.env["INSTALL"]
        self.install()  # the same command again

    def test_a_read_that_is_cut_short_is_not_another_build(self):
        self.ready()
        resolution = self.resolution()
        self.env["INSTALL"] = "late-and-cut"
        failure = self.install_refused("The phone now holds the new build.", *resolution)
        self.assertNotIn("another build", failure)
        self.refused("Could not read the installed APK whole.", "install", "phone")

    def test_a_failed_install_is_told_when_adb_is_gone_too(self):
        self.ready()
        self.env["INSTALL"] = "late-and-no-adb"
        failure = self.install_refused("Cannot tell which build the phone holds", *self.resolution())
        self.assertIn("The install failed: adb failed (1).", failure)

    def test_a_build_on_the_phone_is_known_though_a_later_step_failed(self):
        self.squash_in_second_worktree()
        self.env["COMPILE"] = "Failure"
        self.install_refused("The speed compilation is not confirmed.", *self.resolution())
        del self.env["COMPILE"]
        (self.repo / "mobile/code").write_text("next")
        self.commit("combined change")
        self.publish()
        self.command("full")
        self.preview()
        self.install()

    def test_an_install_that_changed_nothing_is_not_a_success(self):
        self.ready()
        self.env["INSTALL"] = "nothing"
        self.install_refused("The phone still holds the old build.", *self.resolution())

    def test_every_step_that_fails_after_the_install_is_reported(self):
        self.ready()
        self.env.update(COMPILE="Failure", BLOCK="post")
        failure = self.install_refused("The phone now holds the new build.", *self.resolution())
        self.assertIn("The speed compilation is not confirmed. The phone said: Failure", failure)
        self.assertIn("The records check found a new gap.", failure)
        self.assertIn("Records before the update: checked. Records after the update: the check failed.", failure)

    def test_what_the_phone_may_say_when_it_compiled_the_app(self):
        self.ready()
        resolution = self.resolution()
        for said in ("Success", "success", "Warning: a flag is deprecated.\\nSuccess", "[com.harmonichq.android] Success",
                     "Final Status: PERFORMED", "Final Status: SKIPPED"):
            with self.subTest(said=said):
                self.env["COMPILE"] = said
                self.install(*resolution)
                resolution = ()  # the build is known from here on
        for said in ("Failure", "", "Success\\nFailure", "Unsuccessful", "No success", "Final Status: FAILED", "Final Status: CANCELLED"):
            with self.subTest(said=said):
                self.env["COMPILE"] = said
                self.install_refused("The speed compilation is not confirmed.")

    def test_another_signing_key_is_refused_before_connor_is_asked(self):
        self.ready()
        self.installed.write_bytes(b"signed with another key")
        for args in ((), ("--approved", self.approval, *self.resolution())):
            with self.subTest(args=args):
                refusal = self.refused("The build on the phone is signed with another key", "install", "phone", *args)
                self.assertIn("Never uninstall the app", refusal)
                self.assertNotIn("add --approved", refusal)
        self.installed.write_bytes(b"not signed")
        self.refused("Cannot read the signing key of the build on the phone.", "install", "phone")
        self.assertNotIn("install", self.actions())

    def test_the_preview_needs_the_phone_and_the_sdk(self):
        self.ready()
        (self.home / "gone").touch()
        refusal = self.refused("adb failed (1).", "install", "phone")
        self.assertNotIn("add --approved", refusal)
        (self.home / "gone").unlink()
        del self.env["ANDROID_HOME"]
        self.refused("Cannot compare signing keys", "install", "phone")
        (self.repo / "local.properties").write_text(f"sdk.dir={self.home}/sdk\n")
        self.command("full")
        self.preview()


if __name__ == "__main__":
    unittest.main()

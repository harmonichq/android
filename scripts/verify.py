#!/usr/bin/env python3
"""Local Android checks, reviewed squash merges and approved installs."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from tempfile import NamedTemporaryFile

REPO = "harmonichq/harmonic-diabetes"
PACKAGE = "com.harmonichq.android"
APK = Path("mobile/build/outputs/apk/release/mobile-release.apk")
FULL = [":mobile:assembleRelease", "testDebugUnitTest", ":harmonic-ui:verifyRoborazziDebug"]
LOCAL = Path("local.properties")
G7_KEYS = Path("harmonic-g7/g7-keys.txt")


def require(condition, message):
    if not condition:
        raise SystemExit(message)


def run(*command, **kwargs):
    return subprocess.run(command, check=True, **kwargs)


def git(*args):
    return run("git", *args, stdout=subprocess.PIPE, text=True).stdout.strip()


def remote_main():
    git("fetch", "origin", "+refs/heads/main:refs/remotes/origin/main")
    return git("rev-parse", "refs/remotes/origin/main")


def digest(data):
    return hashlib.sha256(data).hexdigest()


def optional(path):
    try:
        return path.read_bytes()
    except FileNotFoundError:
        return None


def inputs():
    require(os.getenv("GITHUB_ACTIONS") != "true", "Local verification only.")
    properties = Path(os.getenv("GRADLE_USER_HOME", Path.home() / ".gradle")) / "gradle.properties"
    files = [optional(path) for path in (LOCAL, properties, G7_KEYS)]
    opts = [os.getenv(key, "") for key in
            ("GRADLE_OPTS", "JAVA_OPTS", "_JAVA_OPTIONS", "JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS")]
    # PumpX2 can come from outside the tested tree through either Java system
    # properties or local.properties. Allow only the ordinary disabled setting.
    for data in [files[0], files[1], *[opt.encode() for opt in opts]]:
        for line in (data or b"").splitlines():
            if b"use_local_pumpx2" in line:
                require(re.fullmatch(rb"\s*use_local_pumpx2\s*=\s*false\s*", line),
                        "Disable local PumpX2 dependencies before verifying.")
    java = Path(os.environ["JAVA_HOME"]) / "bin/java" if os.getenv("JAVA_HOME") else "java"
    version = run(java, "-version", stdout=subprocess.PIPE, stderr=subprocess.STDOUT).stdout
    return digest(json.dumps([digest(f) if f is not None else None
                              for f in files + [version]] + opts).encode())


def snapshot():
    require(not git("status", "--porcelain", "--untracked-files=normal"), "Commit or remove changes first.")
    return dict(commit=git("rev-parse", "HEAD"), tree=git("rev-parse", "HEAD^{tree}"), inputs=inputs())


def replace(path, data):
    path.parent.mkdir(parents=True, exist_ok=True)
    with NamedTemporaryFile(dir=path.parent, delete=False) as tmp:
        tmp.write(data)
    Path(tmp.name).replace(path)


def save(path, record):
    data = json.dumps(record).encode()
    replace(path, json.dumps(dict(record=record, checksum=digest(data))).encode())


def load(path):
    try:
        envelope = json.loads(path.read_bytes())
        record = envelope["record"]
        if isinstance(record, dict) and envelope["checksum"] == digest(json.dumps(record).encode()):
            return record
    except (FileNotFoundError, ValueError, TypeError, KeyError):
        pass
    return {}


def reports(module):
    # Plain Kotlin modules wire testDebugUnitTest to test. Pictures run UI tests.
    for task in ("testDebugUnitTest", "test"):
        yield from module.glob(f"build/test-results/{task}/*.xml")


def checks(tasks, modules, signing=()):
    # Gradle can succeed on a module with no tests. Only count reports
    # produced (or restored from Gradle's cache) by this invocation.
    for module in modules:
        for report in reports(module):
            report.unlink()
    started = time.monotonic()
    status = subprocess.call(["./gradlew", "--continue", "--stacktrace", "--no-daemon",
                              "--max-workers=2", *tasks, *signing])
    if tasks == FULL:
        for script in ("scripts/test_check_records.py", "scripts/test_verify.py"):
            status |= subprocess.call([sys.executable, "-B", script])
    total = failed = skipped = 0
    for module in modules:
        previous = total - skipped
        for report in reports(module):
            tests = ET.parse(report).getroot()
            total += int(tests.get("tests", 0))
            failed += int(tests.get("failures", 0)) + int(tests.get("errors", 0))
            skipped += int(tests.get("skipped", 0))
            for case in tests.iter("testcase"):
                for error in case.findall("failure") + case.findall("error"):
                    print(f"FAILED {case.get('classname')} > {case.get('name')}: {error.get('message')}",
                          file=sys.stderr)
        if tasks != FULL:
            require(total - skipped > previous, f"No tests ran for {module}.")
    minutes, seconds = divmod(int(time.monotonic() - started), 60)
    counts = f"{total} tests, {failed} failed, {skipped} skipped; {minutes}m {seconds}s"
    require(not status and total > skipped and not failed, f"Checks failed: {counts}")
    return counts


def suite(signing):
    return checks(FULL, [path.parent for path in Path().glob("*/build.gradle")], signing)


def selection(args):
    if args.command == "full":
        return FULL
    if args.docs:
        require(not args.tasks and not args.tests, "Use --docs alone.")
        return ["--docs"]
    require(args.tasks and all(re.fullmatch(r":[a-z0-9-]+:(test|testDebugUnitTest)|:harmonic-ui:verifyRoborazziDebug", task)
                               for task in args.tasks), "Provide explicit module test or picture tasks.")
    if args.tests:
        require(len(args.tasks) == 1 and all(re.fullmatch(r"[\w.*$ ?-]+", t) and not t.startswith("-")
                                             for t in args.tests), "Filter a single task with --tests.")
    return args.tasks + [value for pattern in args.tests for value in ("--tests", pattern)]


def verify(args, store, extra):
    full = args.command == "full"
    # A failing rerun must not leave another route to a green result.
    targeted = store / "targeted" / (git("rev-parse", "HEAD") + ".json")
    complete = store / "full" / (git("rev-parse", "HEAD^{tree}") + ".json")
    targeted.unlink(missing_ok=True)
    complete.unlink(missing_ok=True)
    require(not extra, "Unexpected arguments.")
    tasks = selection(args)
    before = snapshot()
    report = dict(before, tasks=tasks)
    if tasks == ["--docs"]:
        base = remote_main()
        files = git("diff", "--no-renames", "--name-only", "-z", base, "HEAD").rstrip("\0").split("\0")
        require(all(f.endswith(".md") for f in files), "Expected a Markdown-only change.")
        git("diff", "--check", base, "HEAD")
    elif full:
        APK.unlink(missing_ok=True)
        counts = suite([])
        data = APK.read_bytes()
        require(data, "Empty release APK.")
        report["apk"] = digest(data)
        replace(store / "apks" / (report["apk"] + ".apk"), data)
    else:
        checks(tasks, {Path(t.split(":")[1]) for t in args.tasks})
    require(snapshot() == before, "Commit or inputs changed during verification.")
    if full:
        save(store / "builds" / (report["apk"] + ".json"), report)
    save(complete if full else targeted, report)
    label = "FULL SUITE" if full else "TARGETED"
    print(f"{label} PASSED on {before['commit']}: {counts if full else ' '.join(tasks)}")


def merge(args, store):
    current = snapshot()
    require(current["commit"] == args.sha, "Check out the reviewed commit.")
    path = store / "full" / (current["tree"] + ".json")
    report = load(path)
    if report.get("tasks") != FULL or report.get("commit") != args.sha:
        require(args.risk == "small", "Run the full suite on the reviewed commit.")
        path = store / "targeted" / (args.sha + ".json")
        report = load(path)
    require(current.items() <= report.items(), "Run matching checks on the reviewed commit.")
    git("merge-base", "--is-ancestor", remote_main(), args.sha)
    pr = [str(args.number), "--repo", REPO]
    info = json.loads(run("gh", "pr", "view", *pr, "--json", "headRefOid,baseRefName,state",
                          stdout=subprocess.PIPE).stdout)
    require(info == dict(headRefOid=args.sha, baseRefName="main", state="OPEN"),
            "Expected the reviewed head of an open PR to main.")
    require(snapshot() == current and load(path) == report, "Commit, checks or inputs changed.")
    run("gh", "pr", "merge", *pr, "--squash", "--match-head-commit", args.sha)


def installed_digest(adb):
    location = run(*adb, "shell", "pm", "path", PACKAGE, stdout=subprocess.PIPE).stdout.decode().strip()
    require(re.fullmatch(r"package:/[a-zA-Z0-9_./=~+-]+\.apk", location),
            "Cannot identify a single installed APK.")
    data = run(*adb, "exec-out", "cat", location.removeprefix("package:"), stdout=subprocess.PIPE).stdout
    require(data, "Could not read the installed APK.")
    return digest(data)


def install(args, store):
    require(args.serial.strip(), "Specify the approved serial.")
    # The full pass must match these inputs, so a key file here was in its build too.
    require(G7_KEYS.exists(), "This build has no sensor keys, so it cannot read the G7 directly. "
            f"Run the full suite and the install from a worktree that has {G7_KEYS}.")
    current = snapshot()
    main = current["commit"]
    require(main == remote_main(), "Expected current remote main.")
    path = store / "full" / (current["tree"] + ".json")
    report = load(path)
    require(report.get("tasks") == FULL and report["tree"] == current["tree"]
            and report["inputs"] == current["inputs"], "Run the full suite on this tree with these inputs.")
    apk = store / "apks" / (report["apk"] + ".apk")
    require(digest(apk.read_bytes()) == report["apk"], "Tested APK changed. Run full suite.")
    print(f"Build from {report['commit']} for main {main} on {args.serial}. APK SHA-256 {report['apk']}.", flush=True)
    approval = digest(json.dumps([args.serial, main, report["apk"]]).encode())
    if args.approved is None:
        require(args.resolve is None, "Resolution also requires approval.")
        print(f"Preview only. Once Connor approves this device and build, add --approved {approval}")
        return
    require(args.approved == approval, "Device or build differs from approval. Preview again.")

    adb = ["adb", "-s", args.serial]
    observed = installed_digest(adb)
    installs = store / "installed" / digest(args.serial.encode())
    previous = load(installs / (observed + ".json")) or load(store / "builds" / (observed + ".json"))
    if args.resolve is not None:
        require(args.resolve == observed, "Installed build changed. Reconcile again with Connor.")
    elif previous.get("apk") != observed or (previous["tree"] != current["tree"] and
                          subprocess.call(["git", "merge-base", "--is-ancestor",
                                           previous["commit"], main]) != 0):
        sys.exit(f"Reconcile installed APK {observed} and candidate {report['apk']} with Connor "
                 f"before adding --resolve {observed}.")

    def records():
        run(sys.executable, "-B", "scripts/check-records.py",
            env=dict(os.environ, ANDROID_SERIAL=args.serial))

    records()
    require(remote_main() == main and snapshot() == current and load(path) == report
            and installed_digest(adb) == observed and digest(apk.read_bytes()) == report["apk"],
            "Build or device changed during checks.")
    run(*adb, "install", "-r", apk)
    print(f"Installed on {args.serial}. Checking the installed build and records.", flush=True)
    try:
        result = run(*adb, "shell", "cmd", "package", "compile", "-m", "speed", "-f", PACKAGE,
                     stdout=subprocess.PIPE)
        require(result.stdout.strip() == b"Success", "Speed compilation failed.")
        require(installed_digest(adb) == report["apk"], "Installed APK differs from tested build.")
        save(installs / (report["apk"] + ".json"), dict(current, apk=report["apk"]))
    finally:
        records()


def main():
    parser = argparse.ArgumentParser(description=__doc__, allow_abbrev=False)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("full")
    target = commands.add_parser("targeted", allow_abbrev=False)
    target.add_argument("tasks", nargs="*")
    target.add_argument("--docs", action="store_true")
    target.add_argument("--tests", action="append", default=[])
    pr = commands.add_parser("merge", allow_abbrev=False)
    pr.add_argument("number", type=int)
    pr.add_argument("sha")
    pr.add_argument("risk", choices=["small", "risky"])
    device = commands.add_parser("install", allow_abbrev=False)
    device.add_argument("serial")
    device.add_argument("--approved", help="value from preview after approval for this device and APK")
    device.add_argument("--resolve")
    args, extra = parser.parse_known_args()
    github = args.command == "full" and os.getenv("GITHUB_ACTIONS") == "true"
    if github:
        require(all(x.startswith("-DRELEASE_") for x in extra), "Unexpected signing arguments.")
    elif args.command in ("merge", "install"):
        require(not extra, "Unexpected arguments.")
    os.chdir(Path(__file__).resolve().parents[1])
    if not LOCAL.exists():
        LOCAL.touch()
    if github:
        head = git("rev-parse", "HEAD")
        require(not git("status", "--porcelain"), "Expected clean checkout.")
        counts = suite(extra)
        require(git("rev-parse", "HEAD") == head and not git("status", "--porcelain"),
                "Checkout changed during checks.")
        print(f"GitHub checks passed on {head}: {counts}")
        return
    store = Path(git("rev-parse", "--git-common-dir")) / "verification"
    if args.command == "merge":
        merge(args, store)
    elif args.command == "install":
        install(args, store)
    else:
        verify(args, store, extra)


if __name__ == "__main__":
    try:
        main()
    except subprocess.CalledProcessError as error:
        sys.exit(f"{error.cmd[0]} failed ({error.returncode}).")
    except (OSError, ValueError) as error:
        sys.exit(str(error))

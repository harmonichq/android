#!/usr/bin/env bash
# The whole check of this commit: the release build, every module's tests, the engine's Python
# tests, the picture check and the test of check-records.py. Run it once, on the final commit of a
# risky change; a small one does not need it (AGENTS.md, "Before a push"). GitHub runs this same
# script on main after a merge, and not on a pull request.
# Extra arguments go to Gradle. The last line says PASSED or FAILED, the commit and the counts.
set -uo pipefail
cd "$(dirname "$0")/.."

commit=$(git rev-parse --short=8 HEAD)
if [ -n "$(git status --porcelain)" ]; then
  echo "FULL SUITE NOT RUN on $commit: commit or remove these first, so that what is tested is the commit."
  git status --short
  exit 2
fi
[ -f local.properties ] || touch local.properties # build.gradle reads it, and git ignores it

start=$SECONDS
# --continue, so one failure does not hide the others.
./gradlew --continue --stacktrace \
  :mobile:assembleRelease testDebugUnitTest :harmonic-ui:verifyRoborazziDebug "$@"
status=$?
python3 -B scripts/test_check_records.py || status=1

if [ "$(git rev-parse --short=8 HEAD)" != "$commit" ] || [ -n "$(git status --porcelain)" ]; then
  echo "FULL SUITE VOID: the files or the commit changed while $commit was being tested."
  git status --short
  exit 2
fi

counts=$(python3 - <<'PY'
import glob, sys, xml.etree.ElementTree as ET
total = dict.fromkeys(('tests', 'failures', 'errors', 'skipped'), 0)
# A folder with no build.gradle is a removed module's leftover output.
for gradle in glob.glob('*/build.gradle'):
    module = gradle.split('/')[0]
    for task in ('testDebugUnitTest', 'test'):
        for report in glob.glob(f'{module}/build/test-results/{task}/*.xml'):
            suite = ET.parse(report).getroot()
            for name in total:
                total[name] += int(suite.get(name, 0))
            # What each failed test said: Gradle prints only its name and line.
            for case in suite.iter('testcase'):
                for said in case.findall('failure') + case.findall('error'):
                    print(f"FAILED {case.get('classname')} > {case.get('name')}: {said.get('message')}", file=sys.stderr)
print(f"{total['tests']} tests, {total['failures'] + total['errors']} failed, {total['skipped']} skipped")
PY
)
result=PASSED
[ $status -eq 0 ] || result=FAILED
echo "FULL SUITE $result on $commit: $counts; release build, Python engine tests and pictures included; $(((SECONDS - start) / 60))m $(((SECONDS - start) % 60))s"
exit $status

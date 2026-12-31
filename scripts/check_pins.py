#!/usr/bin/env python3
"""Fail when CI could run something that was not reviewed: an action by tag, or Gradle without its checksum."""
from pathlib import Path
import re
import sys

root = Path(__file__).resolve().parents[1]
errors = []
for path in sorted((root / ".github/workflows").glob("*.y*ml")):
    for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        match = re.search(r"\buses[\"']?\s*:\s*[\"']?([^\s\"'#]+)", line)
        if match and not match[1].startswith("./") and not re.fullmatch(r"[^@\s]+@[0-9a-f]{40}", match[1]):
            errors.append(f"{path.relative_to(root)}:{number}: use a full commit SHA ({match[1]})")
wrapper = (root / "gradle/wrapper/gradle-wrapper.properties").read_text(encoding="utf-8")
# After a Gradle upgrade: take the new value from https://gradle.org/release-checksums/
if not re.search(r"^distributionSha256Sum=[0-9a-f]{64}$", wrapper, re.M):
    errors.append("gradle/wrapper/gradle-wrapper.properties: distributionSha256Sum is missing")
if errors:
    print("\n".join(errors), file=sys.stderr)
    sys.exit(1)
print("PASS: actions and the Gradle download are pinned")

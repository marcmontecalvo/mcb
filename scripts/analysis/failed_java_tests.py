"""Print each failing test of one mcb-core module and its message. Usage: failed_java_tests.py creative"""

import sys
import xml.etree.ElementTree as ET
from pathlib import Path

RESULTS = (
    Path(__file__).resolve().parents[2]
    / "mcb-core"
    / sys.argv[1]
    / "build/test-results/test"
)

for report in sorted(RESULTS.glob("*.xml")):
    for case in ET.parse(report).getroot().iter("testcase"):
        for failure in [*case.findall("failure"), *case.findall("error")]:
            print(case.get("name"), "|", (failure.get("message") or "")[:420])

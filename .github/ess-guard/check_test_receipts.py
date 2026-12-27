#!/usr/bin/env python3
"""Assert every selected class executed; report not-executed/skips and fail on any error."""
import sys,collections
from pathlib import Path
from xml.etree import ElementTree as ET
if len(sys.argv)!=3: sys.exit('Usage: check_test_receipts.py reports-dir expected-selection.csv')
expected=set(Path(sys.argv[2]).read_text(encoding='utf-8-sig').strip().split(','))
if not expected or '' in expected: sys.exit('Missing expected test classes.')
totals={k:0 for k in ('tests','failures','errors','skipped')}
per_class=collections.defaultdict(lambda:dict(tests=0,failures=0,errors=0,skipped=0))
files=list(Path(sys.argv[1]).glob('TEST-*.xml'))
for p in files:
    root=ET.parse(p).getroot()
    # Nested test classes are represented by outer name plus $Inner.
    name=root.attrib.get('name','').rsplit('.',1)[-1].split('$',1)[0]
    for key in totals:
        n=int(root.attrib.get(key,0))
        totals[key]+=n
        per_class[name][key]+=n
missing=sorted(expected-set(per_class))
not_executed=sorted(n for n in expected&set(per_class) if per_class[n]['tests']<=per_class[n]['skipped'])
skipped={n:v['skipped'] for n,v in per_class.items() if v['skipped']}
print(f'{len(files)} receipt files; {totals}; expected classes={len(expected)}; missing={missing}; fully skipped={not_executed}; skipped cases={skipped}')
if not files or missing or not_executed or totals['tests']<=totals['skipped'] or totals['failures'] or totals['errors']:
    raise SystemExit(1)

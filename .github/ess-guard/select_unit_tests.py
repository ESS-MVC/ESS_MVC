#!/usr/bin/env python3
"""Select ordinary Java tests; list opted-out suites explicitly, never present this as full-suite."""
import sys,re
from pathlib import Path
# Spring application real DB and explicitly gated fixtures have dedicated isolated test plans.
# Native tests with SpringBootTest are run only in sanctioned DB/test-specific environment.
files=sorted(Path('backend/src/test/java').rglob('*Test.java'))
selected, omitted=[], []
for path in files:
    source=path.read_text(encoding='utf-8-sig')
    if re.search(r'@(?:SpringBootTest|EnabledIfEnvironmentVariable|EnabledIfSystemProperty)\b',source):
        omitted.append(path.stem)
    else:
        selected.append(path.stem)
if not selected or len(selected)!=len(set(selected)):
    sys.exit('No tests or ambiguous duplicate simple class names; update scope deliberately.')
print('Regression selection:',len(selected),'unit/controller classes',file=sys.stderr)
print('Dedicated DB/opt-in classes (NOT claimed here): '+', '.join(omitted),file=sys.stderr)
print(','.join(selected))

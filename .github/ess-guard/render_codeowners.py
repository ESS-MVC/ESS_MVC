#!/usr/bin/env python3
"""Explicit local bootstrap: print valid rules from the configured policy. Does not write files."""
from pathlib import Path
import csv,json,sys
from guard import OWNERS,normalized_members
root=Path(__file__).resolve().parent
policy=json.loads((root/'policy.json').read_text(encoding='utf-8'))
members=normalized_members(policy)
fmt=lambda keys:' '.join('@'+members[x] for x in sorted(set(keys)))
print('# Generated from verified ESS_MVC ownership.tsv. Use on main and dev.')
print('* '+fmt(['khoi']))
print('/.github/ '+fmt(['khoi']))
print('/backend/src/main/resources/db/migration/ '+fmt(['khoi']))
# Unambiguous directories permit new direct-child files; guard checks direct parent exactly.
for path,who in policy['new_directories'].items():
    print('/'+path+'/* '+fmt([who,'khoi']))
for row in csv.DictReader((root/'ownership.tsv').open(encoding='utf-8-sig'),delimiter='\t'):
    p=row['Tap_tin']; owner=OWNERS[row['Thanh_vien_chinh']]
    who=[owner,'khoi']
    if row['Phoi_hop_khong_dong_so_huu'].strip() or p in policy['shared_regions'] or p in policy['always_review']:
        who.append('khoi')
    # Every current path is source-controlled and exact; no wildcard interpretation.
    if any(x in p for x in (' ','*','?','[',']','!','#','\\')):
        sys.exit('Unsupported CODEOWNERS path: '+p)
    print('/'+p+' '+fmt(who))

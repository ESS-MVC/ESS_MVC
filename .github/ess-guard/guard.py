#!/usr/bin/env python3
"""Trusted base-branch ESS_MVC change guard; never import or run PR code."""
import argparse, csv, io, json, os, re, subprocess, sys, urllib.request
from pathlib import PurePosixPath

OWNERS = {'Khôi':'khoi','Đông':'dong','Dương':'duong','Hoàng':'hoang'}
PREFIX = '.github/ess-guard/'
MIGRATION = 'backend/src/main/resources/db/migration/'
ALLOWED_FILE_TYPES = {'.java','.html','.css','.js','.properties','.json','.xml','.md','.txt','.xlsx','.csv','.png','.svg','.yml','.yaml'}
USER = re.compile(r'[A-Za-z0-9](?:[A-Za-z0-9]|-(?=[A-Za-z0-9])){0,38}\Z')
SHA = re.compile(r'[0-9a-f]{40}\Z')
REPO = re.compile(r'[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+\Z')
class Refusal(Exception): pass
def deny(msg):
    raise Refusal(msg)
def git(*args):
    return subprocess.check_output(['git', '-c', 'core.quotepath=false', *args])
def blob(ref,path):
    return git('show',ref+':'+path)
def policy_from_base(base):
    config = json.loads(blob(base,PREFIX+'policy.json'))
    rows = list(csv.DictReader(io.StringIO(blob(base,PREFIX+'ownership.tsv').decode('utf-8-sig')),delimiter='\t'))
    matrix = {}
    for row in rows:
        p = row['Tap_tin']; owner = OWNERS.get(row['Thanh_vien_chinh'])
        if not owner or p in matrix: deny('Invalid trusted ownership row: '+p)
        matrix[p] = (owner, bool(row['Phoi_hop_khong_dong_so_huu'].strip()))
    if len(matrix)!=742: deny('Ownership baseline must contain the verified 742 rows.')
    if config.get('schema_version')!=1 or set(config.get('members',{}))!=set(OWNERS.values()):
        deny('Unrecognized base policy.')
    return config,matrix
def normalized_members(config):
    members=config['members']
    if any(not isinstance(v,str) or not USER.fullmatch(v) for v in members.values()):
        deny('Bootstrap incomplete: configure four verified GitHub usernames in trusted base first.')
    result={k:v.casefold() for k,v in members.items()}
    if len(set(result.values()))!=4: deny('Each role requires a distinct GitHub login.')
    return result
def raw_changes(base,head):
    raw=git('diff','--raw','-z','-M','-C','--find-copies-harder','--no-ext-diff',base,head,'--')
    parts=raw.split(b'\0'); i=0
    while i<len(parts)-1:
        header=parts[i].decode('ascii').split(); i+=1
        if len(header)!=5 or not header[0].startswith(':'): deny('Unexpected raw Git diff.')
        old_mode=header[0][1:]; new_mode=header[1]; kind=header[4][0]
        if kind not in 'AMDRCT': deny('Unsupported change type '+kind)
        p=parts[i].decode('utf-8'); i+=1
        if kind in 'RC':
            n=parts[i].decode('utf-8'); i+=1
            yield (kind,p,n,old_mode,new_mode)
        else:
            yield (kind,p,p,old_mode,new_mode)
def valid_path(path):
    p=PurePosixPath(path)
    if (not path or path.startswith('/') or '\\' in path or ':' in path or
            any(ch<='\x1f' or ch=='\x7f' for ch in path) or
            any(x in ('','.','..') for x in path.split('/')) or p.as_posix()!=path):
        deny('Noncanonical path: '+repr(path))
    if any(x.casefold()=='.git' for x in p.parts): deny('Git metadata path not allowed.')
    return p
def frozen(path,config):
    return (path.startswith(MIGRATION) or '/db/migration/' in path.lower()
            or path in config.get('always_frozen',[]))
def owner_for(path, matrix, config):
    if path in matrix: return matrix[path]
    p=valid_path(path)
    if not path.startswith('backend/src/'): deny('Unowned/protected path: '+path)
    if path in config.get('explicit_new_paths',{}):
        o=config['explicit_new_paths'][path]
        if o not in OWNERS.values() or o=='khoi': deny('Invalid new path grant: '+path)
        return o,True
    owner=config.get('new_directories',{}).get(p.parent.as_posix())
    if '/java/' in path:
        allowed={'.java'}
    elif '/templates/' in path:
        allowed={'.html'}
    elif '/static/' in path:
        allowed={'.css','.js','.png','.svg'}
    elif path.startswith('backend/src/test/resources/test-data/'):
        allowed={'.xlsx','.csv','.json','.txt'}
    else:
        allowed=set()
    if not owner or p.suffix.lower() not in allowed or p.name.startswith('.'):
        deny('New or unowned path requires an exact base-side grant: '+path)
    # New files in unambiguous trusted directories have the directory owner.
    return owner,True
def code_mask(s):
    """Mask comments and strings (including text blocks) to locate Java braces safely."""
    pat=re.compile(r'//[^\n]*|/\*[\s\S]*?\*/|"""[\s\S]*?"""|"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])*\'')
    return pat.sub(lambda m: ''.join('\n' if c=='\n' else ' ' for c in m.group()),s)
def matching(mask,start,op,cl):
    depth=0
    for i in range(start,len(mask)):
        if mask[i]==op: depth+=1
        elif mask[i]==cl:
            depth-=1
            if depth==0: return i+1
    deny('Unbalanced shared Java block.')
def java_regions(s,region):
    mask=code_mask(s); result=[]
    # Imports are reviewed as shared wiring. Protected method/class annotations and fields remain exact.
    for m in re.finditer(r'(?m)^import\s+(?:static\s+)?[^;]+;[^\S\n]*\n?',mask):
        result.append((m.start(),m.end(),'import'))
    for name in region.get('fields',[]):
        p=re.compile(r'(?m)^ {4}private[ \t]+final[ \t]+[^;\n=]+\b'+re.escape(name)+r'[ \t]*;[^\S\n]*\n?')
        found=list(p.finditer(mask))
        if len(found)>1: deny('Ambiguous shared field: '+name)
        if found: result.append((found[0].start(),found[0].end(),'field#'+name))
    for name in region.get('methods',[]):
        p=re.compile(r'(?m)^ {4}(?:(?:public|protected|private|static|final|synchronized)[ \t]+)*[A-Za-z_$][\w$.<>, ?\[\]]+[ \t]+'+re.escape(name)+r'[ \t]*\(')
        found=list(p.finditer(mask))
        if not found: deny('Missing declared shared method: '+name)
        for i,m in enumerate(found):
            paren=mask.index('(',m.start(),m.end()); after=matching(mask,paren,'(',')')
            body=mask.find('{',after)
            if body<0 or ';' in mask[after:body]: deny('Missing shared method body: '+name)
            end=matching(mask,body,'{','}')
            start=m.start()
            # Include immediately preceding one-line method mapping annotations only.
            while start>0:
                prev_start=mask.rfind('\n',0,start-1)+1
                if not mask[prev_start:start].lstrip().startswith('@'): break
                start=prev_start
            result.append((start,end,name+'#'+str(i)))
    for name in region.get('type_blocks',[]):
        p=re.compile(r'(?m)^    (?:public\s+|static\s+|final\s+)*class\s+'+re.escape(name)+r'\b[^\{]*\{')
        found=list(p.finditer(mask))
        if len(found)!=1: deny('Ambiguous shared nested type: '+name)
        m=found[0]; start=m.start()
        while start>0:
            prev_start=mask.rfind('\n',0,start-1)+1
            if not mask[prev_start:start].lstrip().startswith('@'): break
            start=prev_start
        result.append((start,matching(mask,m.end()-1,'{','}'),name))
    return result
def redact(text,region):
    if 'html_blocks' in region:
        spans=[]
        for i,b in enumerate(region['html_blocks']):
            if text.count(b['start'])!=1: deny('Shared form/fragment marker missing or duplicated.')
            start=text.index(b['start']); end=text.find(b['end'],start)
            if end<0: deny('Shared fragment end missing.')
            spans.append((start,end+len(b['end']),'html#'+str(i)))
    else:
        spans=java_regions(text,region)
    # Consolidate imports individually by deleting just import statements; all other text remains strict.
    out=[]; current=0
    for start,end,name in sorted(spans):
        if start<current: deny('Overlapping shared regions.')
        out.append(text[current:start]); out.append('' if name=='import' or name.startswith('field#') else '<ESS_SHARED:'+name+'>'); current=end
    out.append(text[current:])
    return ''.join(out)
def enforce_shared_region(path, base, head, region):
    before=blob(base,path).decode('utf-8-sig').replace('\r\n','\n')
    after=blob(head,path).decode('utf-8-sig').replace('\r\n','\n')
    if redact(before,region)!=redact(after,region):
        deny('Shared file changed outside authorized handler/fragment: '+path)
def validate_case_collisions(paths):
    seen={}
    for path in paths:
        if not path: continue
        valid_path(path)
        key=path.casefold()
        if key in seen and seen[key]!=path:
            deny('Nonportable case-collision: '+path+' and '+seen[key])
        seen[key]=path
def scope(base,head,role,config,matrix,promotion=False):
    validate_case_collisions(p.decode('utf-8') for p in git('ls-tree','-r','--name-only','-z',head).split(b'\0'))
    reviews=set(); changes=0
    for kind,src,dst,oldmode,newmode in raw_changes(base,head):
        changes+=1
        if oldmode not in ('000000','100644','100755') or newmode not in ('000000','100644','100755'):
            deny('Symlink/submodule/type mutation is prohibited: '+dst)
        if oldmode not in ('000000',newmode) and newmode!='000000':
            deny('Executable/mode-only change is outside module scope: '+dst)
        for path in set((src,dst)):
            valid_path(path)
            if frozen(path,config): deny('Frozen migration/runtime boundary: '+path)
            assigned,shared=owner_for(path,matrix,config)
            region=config.get('shared_regions',{}).get(path)
            # Shared handler has a narrow approved editable region even when primary owner differs.
            if region:
                if kind!='M' or src!=dst: deny('Shared adapter cannot be deleted, copied or renamed: '+path)
                available=list(region) if promotion else [role]
                tried=[]
                for editable in available:
                    rule=region.get(editable)
                    if rule:
                        try:
                            enforce_shared_region(path,base,head,rule); tried.append(editable)
                            break
                        except Refusal:
                            continue
                if not tried: deny('Protected/shared handler boundaries changed: '+path)
                reviews.add('khoi')
                if assigned!='khoi': reviews.add(assigned)
                continue
            if assigned=='khoi': deny('Core source/test frozen: '+path)
            if not promotion and assigned!=role: deny('Cross-owner change: '+path+' belongs to '+assigned)
            if shared or path not in matrix or path in config.get('always_review',[]):
                reviews.add('khoi')
    if changes==0: deny('No proposed file changes.')
    if promotion: reviews.discard('khoi') # Khôi proposes dev->main and cannot approve own PR.
    else: reviews.discard(role)
    return changes,reviews
def latest_approvals(reviews,head):
    latest={}
    for r in sorted(reviews,key=lambda r:(r.get('submitted_at') or '',r.get('id',0))):
        user=(r.get('user') or {}).get('login','').casefold()
        state=r.get('state')
        if state in ('APPROVED','CHANGES_REQUESTED','DISMISSED'):
            latest[user]=r
    return {u for u,r in latest.items() if r.get('state')=='APPROVED' and r.get('commit_id')==head}
def github_reviews(repo,number,token):
    if not REPO.fullmatch(repo) or not isinstance(number,int) or number<=0: deny('Invalid event repository/PR number.')
    reviews=[]
    for page in range(1,101):
        request=urllib.request.Request('https://api.github.com/repos/'+repo+'/pulls/'+str(number)+'/reviews?per_page=100&page='+str(page),headers={'Authorization':'Bearer '+token,'Accept':'application/vnd.github+json','X-GitHub-Api-Version':'2022-11-28'})
        with urllib.request.urlopen(request,timeout=20) as response:
            rows=json.load(response)
        reviews.extend(rows)
        if len(rows)<100: return reviews
    deny('Review pagination exceeded safety budget.')
def evaluate(base,head,actor,branch,target,same_repo,review_loader):
    if not SHA.fullmatch(base) or not SHA.fullmatch(head): deny('Expected exact event commit hashes.')
    if git('merge-base',base,head).decode().strip()!=base:
        deny('PR branch is behind target; update to the exact current target and rerun.')
    config,matrix=policy_from_base(base); members=normalized_members(config)
    role=next((k for k,v in members.items() if v==actor.casefold()),None)
    if not role: deny('PR author is not a verified member.')
    promotion=target=='main'
    if promotion:
        if not same_repo or branch!='dev' or role!='khoi': deny('main accepts only Khôi promotion from same repo protected dev.')
    elif target!='dev' or config['branch'].get(role)!=branch:
        deny('PR branch/author does not match approved role and target.')
    count,review_roles=scope(base,head,role,config,matrix,promotion)
    # Actual review records read from GitHub, never from PR files or user claims.
    approvals=latest_approvals(review_loader(),head)
    if not promotion and members['khoi'] not in approvals:
        deny('Every feature PR requires verified Khoi approval at exact head. Re-run after review.')
    if promotion and not (set(members.values())-{members['khoi']})&approvals:
        deny('Main promotion needs one independent teammate approval at exact PR head.')
    missing=[members[k] for k in sorted(review_roles) if members[k] not in approvals]
    if missing: deny('Shared change requires current-head approval: '+', '.join(missing)+'. Re-run this check after review.')
    return count,sorted(review_roles)
def main():
    event=json.load(open(os.environ['GITHUB_EVENT_PATH'],encoding='utf-8'))
    pr=event['pull_request']; base=pr['base']['sha']; head=pr['head']['sha']; repo=event['repository']['full_name']
    if git('rev-parse','HEAD').decode().strip()!=base: deny('Guard checkout must be exact event base commit.')
    count,review_roles=evaluate(base,head,pr['user']['login'],pr['head']['ref'],pr['base']['ref'],
            pr['head']['repo']['full_name']==repo,
            lambda: github_reviews(repo,event['number'],os.environ['GITHUB_TOKEN']))
    print('PASS: %d changed Git entries; reviewed roles: %s'%(count,','.join(review_roles) or 'none'))
if __name__=='__main__':
    try: main()
    except (Refusal,KeyError,ValueError,OSError,subprocess.SubprocessError) as e:
        print('FAIL:',e,file=sys.stderr); sys.exit(1)

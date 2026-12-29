#!/usr/bin/env python3
"""Offline safety tests, synthetic temporary Git fixture only; no app/DB/network."""
import contextlib,copy,csv,json,os,pathlib,shutil,subprocess,sys,tempfile
import guard
ROOT=pathlib.Path(__file__).resolve().parents[2]
G=ROOT/'.github/ess-guard'
CFG=json.loads((G/'policy.json').read_text(encoding='utf-8'))
MATRIX=list(csv.DictReader((G/'ownership.tsv').open(encoding='utf-8-sig'),delimiter='\t'))
assert len(MATRIX)==742
M={r['Tap_tin']:r for r in MATRIX}
rows_by_owner={}
for r in MATRIX:
    rows_by_owner.setdefault(guard.OWNERS[r['Thanh_vien_chinh']],[]).append(r['Tap_tin'])
assert {k:len(v) for k,v in rows_by_owner.items()}=={'khoi':317,'dong':86,'duong':45,'hoang':294}
fixture_config=copy.deepcopy(CFG)
fixture_config['members']={r:'guard-fixture-'+r for r in guard.OWNERS.values()}
checks=[]
def report(name):checks.append(name); print('PASS',name)
def expect(name,fn,success=True,contains=''):
    try:
        fn()
    except guard.Refusal as error:
        if success or contains not in str(error):
            raise AssertionError(name+': '+str(error)) from error
    else:
        if not success: raise AssertionError(name+': refusal expected')
    report(name)
def command(*a):
    return subprocess.check_output(['git',*a],stderr=subprocess.STDOUT).decode('utf-8').strip()
def save(p,txt):
    f=pathlib.Path(p); f.parent.mkdir(parents=True,exist_ok=True); f.write_text(txt,encoding='utf-8',newline='\n')
def append(p):
    f=pathlib.Path(p); save(p,f.read_text(encoding='utf-8')+'\n// synthetic guard fixture\n')
def commit():
    command('add','-A'); command('commit','-q','-m','synthetic guard case'); return command('rev-parse','HEAD')
def sha():
    return command('rev-parse','HEAD')
def approval(role,head,state='APPROVED',seq=1):
    return dict(id=seq,submitted_at=f'2026-12-27T12:00:{seq:02}Z',commit_id=head,user={'login':'guard-fixture-'+role},state=state)
def eval_head(base,head,role,reviews=(),target='dev',branch=None,actor=None):
    return guard.evaluate(base,head,actor or 'guard-fixture-'+role,
        branch or CFG['branch'][role],target,True,lambda:list(reviews))
def own(owner):
    candidates=[p for p in rows_by_owner[owner] if (ROOT/p).is_file() and p.endswith('.java') and p not in CFG['shared_regions'] and p not in CFG['always_frozen'] and not M[p]['Phoi_hop_khong_dong_so_huu'].strip()]
    return candidates[0]
dong=own('dong'); hoang=own('hoang'); duong=own('duong')
core=next(p for p in rows_by_owner['khoi'] if '/solver/' in p and p.endswith('.java'))
mig=next(p for p in rows_by_owner['khoi'] if '/db/migration/' in p)
new='backend/src/main/java/com/ess/modules/room/service/GuardProbe.java'
new_wrong='backend/src/main/java/com/ess/config/ProbeConfig.java'
teacher='backend/src/main/java/com/ess/mvc/portal/TeacherPortalMvcController.java'
timeframe='backend/src/main/java/com/ess/mvc/schedule/ScheduleConstraintMvcController.java'
seating='backend/src/main/java/com/ess/mvc/schedule/ScheduleSeatingMvcController.java'
duty='backend/src/main/java/com/ess/modules/lecturer/service/InvigilatorDutyService.java'
template='backend/src/main/resources/templates/mvc/schedule/matrix-actions.html'
reporting='backend/src/main/java/com/ess/mvc/portal/ReportingMvcController.java'
catalog_policy='backend/src/main/java/com/ess/common/util/CampusCatalogPolicy.java'
# Read-only boundary parser probes against real current files.
for p,roles in CFG['shared_regions'].items():
    for role,region in roles.items():
        source=(ROOT/p).read_text(encoding='utf-8-sig')
        assert guard.redact(source,region)!=source
        report('actual shared syntax '+p.rsplit('/',1)[-1])
scratch=ROOT/'mvc-runtime'
assert scratch.is_dir() and scratch.resolve().parent==ROOT.resolve() and scratch.resolve().name=='mvc-runtime'
old=pathlib.Path.cwd()
with tempfile.TemporaryDirectory(prefix='guard-fixture-',dir=scratch) as tmp:
    try:
        temp=pathlib.Path(tmp).resolve()
        assert temp.parent==scratch.resolve() and temp.name.startswith('guard-fixture-')
        os.chdir(temp)
        command('init','-q','-b','fixture')
        command('config','user.name','Synthetic Guard Test')
        command('config','user.email','fixture@example.invalid')
        command('config','core.autocrlf','false')
        command('config','commit.gpgsign','false')
        assert pathlib.Path(command('rev-parse','--show-toplevel')).resolve()==temp
        save('.github/ess-guard/policy.json',json.dumps(fixture_config,ensure_ascii=False))
        save('.github/ess-guard/ownership.tsv',(G/'ownership.tsv').read_text(encoding='utf-8-sig'))
        for p in set([dong,hoang,duong,core,mig,catalog_policy,*CFG['shared_regions']]):
            f=pathlib.Path(p);f.parent.mkdir(parents=True,exist_ok=True);shutil.copyfile(ROOT/p,f)
        command('add','-A');command('commit','-q','-m','synthetic baseline'); base=sha()
        def fresh(edit):
            assert pathlib.Path(command('rev-parse','--show-toplevel')).resolve()==temp
            command('checkout','--detach','-q',base); edit(); return commit()
        for role,path in [('dong',dong),('hoang',hoang),('duong',duong)]:
            h=fresh(lambda:append(path))
            expect('own modified '+role,lambda role=role,h=h:eval_head(base,h,role,[approval('khoi',h)]))
        for role,path in [('dong',dong),('hoang',hoang),('duong',duong)]:
            h=fresh(lambda:pathlib.Path(path).unlink())
            expect('own deleted '+role,lambda role=role,h=h:eval_head(base,h,role,[approval('khoi',h)]))
        h=fresh(lambda:append(dong));expect('exclusive own edit requires actual Khoi approval',lambda:eval_head(base,h,'dong'),False,'approval')
        h=fresh(lambda:append(core));expect('core changed denied',lambda:eval_head(base,h,'khoi'),False,'Core source/test frozen')
        h=fresh(lambda:pathlib.Path(core).unlink());expect('core deletion denied',lambda:eval_head(base,h,'dong'),False,'Core source/test frozen')
        h=fresh(lambda:append(catalog_policy));expect('campus policy frozen',lambda:eval_head(base,h,'hoang',[approval('khoi',h)]),False,'Frozen')
        h=fresh(lambda:append(mig));expect('migration modified denied',lambda:eval_head(base,h,'hoang'),False,'Frozen')
        h=fresh(lambda:save('backend/src/main/resources/db/migration/V34__probe.sql','-- synthetic'));expect('migration addition denied',lambda:eval_head(base,h,'hoang'),False,'Frozen')
        h=fresh(lambda:append(hoang));expect('cross owner denied',lambda:eval_head(base,h,'dong'),False,'Cross-owner')
        h=fresh(lambda:save(new,'class GuardProbe {}'));expect('new file requires review',lambda:eval_head(base,h,'dong'),False,'approval')
        expect('new file exact-head review allowed',lambda:eval_head(base,h,'dong',[approval('khoi',h)]))
        expect('stale review fails',lambda:eval_head(base,h,'dong',[approval('khoi',base)]),False,'approval')
        expect('dismissed latest review fails',lambda:eval_head(base,h,'dong',[approval('khoi',h),approval('khoi',h,'DISMISSED',2)]),False,'approval')
        expect('changed request latest review fails',lambda:eval_head(base,h,'dong',[approval('khoi',h),approval('khoi',h,'CHANGES_REQUESTED',2)]),False,'approval')
        expect('wrong branch denied',lambda:eval_head(base,h,'dong',[approval('khoi',h)],branch='feature/hoang-portal-admin'),False,'branch')
        expect('unverified author denied',lambda:eval_head(base,h,'dong',actor='unknown-fixture'),False,'not a verified member')
        h=fresh(lambda:save(new_wrong,'class ProbeConfig {}'));expect('sensitive generic directory denied',lambda:eval_head(base,h,'hoang',[approval('khoi',h)]),False,'base-side grant')
        h=fresh(lambda:save('unexpected.sh','# only a test'));expect('unowned addition denied',lambda:eval_head(base,h,'dong'),False,'Unowned')
        h=fresh(lambda:save('.github/ess-guard/policy.json',json.dumps({**fixture_config,'members':{'khoi':'attacker'}})));expect('self-edit policy denied',lambda:eval_head(base,h,'dong'),False,'Unowned')
        h=fresh(lambda:save('.github/workflows/spoof.yml','name: fake'));expect('new workflow denied',lambda:eval_head(base,h,'dong'),False,'Unowned')
        def move(p,target):
            pathlib.Path(target).parent.mkdir(parents=True,exist_ok=True);pathlib.Path(p).rename(target)
        def copy_core():
            pathlib.Path(new).parent.mkdir(parents=True,exist_ok=True);shutil.copyfile(core,new)
        h=fresh(copy_core);expect('copy frozen origin denied',lambda:eval_head(base,h,'dong',[approval('khoi',h)]),False,'Core source/test frozen')
        h=fresh(lambda:move(core,new));expect('rename frozen origin denied',lambda:eval_head(base,h,'dong',[approval('khoi',h)]),False,'Core source/test frozen')
        h=fresh(lambda:move(dong,new));expect('rename own within approved directory allowed',lambda:eval_head(base,h,'dong',[approval('khoi',h)]))
        expect('case collision rejected by exact tree path validator',lambda:guard.validate_case_collisions([dong,dong[:-5]+'.JAVA']),False,'case-collision')
        h=fresh(lambda:move(dong,new_wrong));expect('rename to unowned directory denied',lambda:eval_head(base,h,'dong',[approval('khoi',h)]),False,'base-side grant')
        def modify_line(path,needle):
            s=pathlib.Path(path).read_text(encoding='utf-8-sig');assert needle in s
            save(path,s.replace(needle,needle+' /* scoped fixture */',1))
        scenarios=[
            (teacher,'return "mvc/portal/teacher-duties";','duong'),
            (timeframe,'return "mvc/schedule/timeframe";','dong'),
            (seating,'boolean pdf = pdf(format);','hoang'),
            (duty,'return getTeachingDutySchedule(teacherId, null);','duong'),
            (template,'<summary>Xu','hoang'),
            (reporting,'public String overview(','hoang'),
        ]
        for path,needle,role in scenarios:
            h=fresh(lambda path=path,needle=needle:modify_line(path,needle))
            expect('shared valid handler requires Khoi approval '+path.rsplit('/',1)[-1],lambda h=h,role=role:eval_head(base,h,role),False,'approval')
            expect('shared own handler with review '+path.rsplit('/',1)[-1],lambda h=h,role=role:eval_head(base,h,role,[approval('khoi',h)]))
        h=fresh(lambda:modify_line(teacher,'return "mvc/portal/teacher-requests";'));expect('teacher cannot edit Khoi handler',lambda:eval_head(base,h,'duong',[approval('khoi',h)]),False,'handler boundaries')
        h=fresh(lambda:modify_line(timeframe,'return "mvc/schedule/constraints";'));expect('catalog cannot edit HC/SC handler',lambda:eval_head(base,h,'dong',[approval('khoi',h)]),False,'handler boundaries')
        h=fresh(lambda:modify_line(seating,'seating.autoSortAndGenerateSbd(sessionId);'));expect('admin cannot rewrite SBD',lambda:eval_head(base,h,'hoang',[approval('khoi',h)]),False,'handler boundaries')
        h=fresh(lambda:modify_line(duty,'withdrawalSubmissionService.submitLegacy(req);'));expect('lecturer cannot rewrite withdrawal',lambda:eval_head(base,h,'duong',[approval('khoi',h)]),False,'handler boundaries')
        h=fresh(lambda:modify_line(template,'<section class="card" th:fragment="lifecycle">'));expect('admin cannot rewrite lifecycle form',lambda:eval_head(base,h,'hoang',[approval('khoi',h)]),False,'handler boundaries')
        h=fresh(lambda:modify_line(reporting,'String normalizedDepartmentId(String value) {'));expect('admin cannot rewrite master export',lambda:eval_head(base,h,'hoang',[approval('khoi',h)]),False,'handler boundaries')
        h=fresh(lambda:pathlib.Path(teacher).unlink());expect('shared file deletion denied',lambda:eval_head(base,h,'duong',[approval('khoi',h)]),False,'Shared adapter cannot')
        h=fresh(lambda:append(dong));expect('main promotion needs review',lambda:eval_head(base,h,'khoi',target='main',branch='dev'),False,'independent teammate')
        expect('main promotion reviewed',lambda:eval_head(base,h,'khoi',[approval('dong',h)],target='main',branch='dev'))
        expect('feature direct to main denied',lambda:eval_head(base,h,'dong',[approval('khoi',h)],target='main'),False,'only Khôi promotion')
        # The configured production file contains only null placeholders; separate
        # test proves fail closed without replacing actual policy.
        null_policy={**CFG,'members':{role:None for role in guard.OWNERS.values()}}
        expect('bootstrap placeholders reject',lambda:guard.normalized_members(null_policy),False,'Bootstrap incomplete')
        # Reuse a prior sibling parent. Exact-base requirement should reject a behind branch.
        sibling=fresh(lambda:append(duong));h=fresh(lambda:append(hoang));expect('stale branch denied',lambda:eval_head(sibling,h,'hoang'),False,'behind target')
    finally:os.chdir(old)
print(f'OFFLINE GUARD SELFTEST: {len(checks)}/{len(checks)} PASS; temporary fixture cleaned')

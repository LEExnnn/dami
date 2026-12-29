"""Scan the exact Git index, never print matched secrets. Run before making a public commit."""
import hashlib
from pathlib import Path
import re
import subprocess

ROOT=Path(__file__).resolve().parent.parent
def git(*args):
    return subprocess.check_output(['git',*args],cwd=ROOT)

if Path(git('rev-parse','--show-toplevel').decode().strip()).resolve()!=ROOT:
    raise SystemExit("This check requires the standalone sample repository.")
allow={'.md','.py','.mjs','.go','.kt','.gradle','.properties','.mod','.sum','.pro','.txt','.xml',
       '.html','.bat','.sh','.yaml','.json','.gitignore','.dockerignore',''}
skip={'secrets','data','.env','local.properties','.work','.idea','.gradle','build','node_modules',
      'output','out','dist','tmp','family.json','google-services.json'}
guards=[
    r'-----BEGIN (?:[A-Z ]+)?PRIVATE KEY-----',
    r'(?:sk-|gh[pousr]_|github_pat_)[A-Za-z0-9_-]{18,}',
    r'DM[12]\|https://[^|\s]{1,250}\|[a-zA-Z]{1,32}\|[a-zA-Z0-9_-]{43}\|',
    r'(?i)Authorization:\s*Bearer\s+[a-zA-Z0-9_/.+-]{18,}',
    r'(?i)\b[A-Z0-9_.+-]+@[a-z0-9.-]+\.(?:com|net|cn|edu)\b',
    r'(?i)(?:/(?:Users|home)/|[A-Z]:\\+Users\\+)[^\\/\s]+',
    r'(?<!\d)1[3-9]\d{9}(?!\d)',
]
wrapper='gradle/wrapper/gradle-wrapper.jar'
expected='7d3a4ac4de1c32b59bc6a4eb8ecb8e612ccd0cf1ae1e99f66902da64df296172'
issues=[]
count=0
for item in git('ls-files','--stage','-z').split(b'\0'):
    if not item: continue
    count+=1
    info,name=item.split(b'\t',1)
    mode,obj,stage=info.decode().split()
    path=Path(name.decode('utf8'))
    if str(stage)!='0' or mode not in ('100644','100755') or set(path.parts)&skip:
        issues.append((path,'file not approved'))
        continue
    data=git('cat-file','blob',obj)
    if str(path)==wrapper:
        if hashlib.sha256(data).hexdigest()!=expected:issues.append((path,'unexpected wrapper digest'))
        continue
    if path.suffix not in allow or len(data)>512*1024 or b'\0' in data:
        issues.append((path,'unexpected file type or size'))
        continue
    try: text=data.decode('utf-8')
    except UnicodeDecodeError:
        issues.append((path,'binary'))
        continue
    for i,pattern in enumerate(guards,1):
        if re.search(pattern,text) or re.search(pattern,str(path)):
            issues.append((path,'sensitive pattern '+str(i)))
for path,reason in issues:print(path,reason)
if not count or issues:raise SystemExit("Do not publish until issues have been reviewed.")
print(f"Checked {count} indexed files. Review the diff manually before publishing.")

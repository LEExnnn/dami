"""Build an offline x64 Windows distribution with locked dependencies and no household data."""
from pathlib import Path
from hashlib import sha256
from zipfile import ZipFile, ZIP_DEFLATED
from tempfile import TemporaryDirectory
from subprocess import run
import os, shutil, urllib.request

base=Path(__file__).resolve().parent.parent
os.chdir(base)
name='node-v24.24.0-win-x64'
checksum='97cde0e6f2bfc44422cdb37ea507ca06f257b8bd70852ee532d44684e46561fc'
work=Path('.work/win')
work.mkdir(exist_ok=True,parents=True)
runtime=work/(name+'.zip')
if not runtime.exists():
    with urllib.request.urlopen('https://nodejs.org/dist/v24.24.0/'+runtime.name,timeout=120) as r:
        binary=r.read()
    if sha256(binary).hexdigest()!=checksum: raise SystemExit("Node archive checksum mismatch")
    runtime.write_bytes(binary)
if sha256(runtime.read_bytes()).hexdigest()!=checksum: raise SystemExit("Verify official Windows x64 Node archive")
if not Path('windows/node_modules/esbuild').exists():
    run(['npm','ci','--ignore-scripts','--no-audit','--no-fund'],cwd='windows',check=True)
target=Path('windows/service')
go_home=Path(run(['go','env','GOROOT'],check=True,capture_output=True,text=True).stdout.strip())
run(['go','mod','download'],check=True,cwd=target)
run(['go','mod','verify'],check=True,cwd=target)
sys_path=Path(run(['go','list','-m','-f','{{.Dir}}','golang.org/x/sys'],check=True,cwd=target,capture_output=True,text=True).stdout.strip())
scripts={'01-仅在家临时同步':'start','02-安装开机自动同步':'install','03-加密备份':'backup',
         '04-恢复电脑备份':'restore','05-更换家庭码':'rotate','06-运行自检':'check',
         '07-查看状态和家庭码':'show','08-重启后台服务':'restart','09-停用开机同步保留记录':'remove'}
def write_txt(p,s,encoding='utf-8-sig'):
    p.write_bytes((s.strip().replace('\r\n','\n')+'\n').replace('\n','\r\n').encode(encoding))
out=Path('交付/小芽家庭同步-Windows-x64.zip')
out.parent.mkdir(exist_ok=True)
with TemporaryDirectory(dir=work) as tmp:
    folder=Path(tmp)/'SproutSampleHome'
    for d in ['runtime','windows','server']:(folder/d).mkdir(parents=True)
    with ZipFile(runtime) as z:
        for n in ['node.exe','LICENSE']:
            (folder/'runtime'/n).write_bytes(z.read(name+'/'+n))
    run(['node','windows/bundle.mjs',str(folder/'windows')],check=True)
    payload=['runtime/node.exe','runtime/LICENSE','runtime/GO-NOTICES.txt','windows/background.mjs',
        'windows/service-data.mjs','windows/home.mjs','windows/network.mjs','windows/libs.cjs',
        'windows/THIRD-PARTY-NOTICES.txt','server/app.mjs','server/backup.mjs']
    for code in payload:
        if code.endswith('.mjs'):shutil.copyfile(code,folder/code)
    write_txt(folder/'runtime/GO-NOTICES.txt','Go runtime\n\n'+(go_home/'LICENSE').read_text()+
        '\n\ngolang.org/x/sys\n\n'+(sys_path/'LICENSE').read_text())
    manifest=''.join(sha256((folder/file).read_bytes()).hexdigest()+'  '+file+'\n' for file in payload).encode('utf-8')
    (folder/'runtime/payload.sha256').write_bytes(manifest)
    go_env=dict(os.environ,GOOS='windows',GOARCH='amd64',CGO_ENABLED='0')
    exe=folder/'runtime/DamiService.exe'
    run(['go','build','-trimpath','-buildvcs=false','-ldflags','-s -w -X main.payloadDigest='+sha256(manifest).hexdigest(),
         '-o',str(exe.resolve()),'.'],check=True,cwd=target,env=go_env)
    assert exe.read_bytes()[:2]==b'MZ'
    for title,command in scripts.items():
        # ASCII batch contents, double-click entry points. No execution-policy override.
        lines=['@echo off','setlocal DisableDelayedExpansion','chcp 65001 >nul',
            'title Dami Home - '+command,'pushd "%~dp0" || exit /b 1',
            'if not exist "runtime\\node.exe" (echo Please extract the entire ZIP before starting. & pause & exit /b 1)',
            'if not exist "runtime\\DamiService.exe" (echo Please extract the entire ZIP before starting. & pause & exit /b 1)']
        native=command not in ('start','check')
        lines+=['"runtime\\DamiService.exe" '+command if native else '"runtime\\node.exe" --no-warnings "windows\\home.mjs" '+command,
            'set "status=%errorlevel%"','popd']
        if not native:lines.append('pause')
        lines.append('exit /b %status%')
        write_txt(folder/(title+'.cmd'),'\n'.join(lines),'ascii')
    write_txt(folder/'先读我.txt',Path('windows/先读我.txt').read_text())
    shutil.copyfile('windows/Windows家庭部署.html',folder/'Windows家庭部署.html')
    run(['node','--no-warnings',str(folder/'windows/home.mjs'),'check'],check=True)
    files=sorted(p for p in folder.rglob('*') if p.is_file())
    assert len(files)==24
    assert all(not p.is_symlink() for p in files)
    write_txt(folder/'SHA256SUMS.txt','\n'.join(sha256(p.read_bytes()).hexdigest()+'  '+p.relative_to(folder).as_posix() for p in files),'utf-8')
    with ZipFile(out,'w',compression=ZIP_DEFLATED,compresslevel=7) as z:
        for p in files+[folder/'SHA256SUMS.txt']:
            z.write(p,p.relative_to(tmp).as_posix())
    with ZipFile(out) as z:
        assert z.testzip() is None and len(z.namelist())==25
        assert not any(n.endswith(('.sqlite','.dami','.json','.key','.pem','.jpg')) for n in z.namelist())
        for n in z.namelist():
            if n.endswith('.cmd'):
                data=z.read(n).decode('ascii')
                assert '\n' not in data.replace('\r\n','') and 'runtime\\node.exe' in data
    shutil.copyfile('windows/Windows家庭部署.html',out.parent/'Windows家庭部署.html')
    print(out,out.stat().st_size,'bytes',sha256(out.read_bytes()).hexdigest())
